package edu.whut.cs.bi.rag.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import edu.whut.cs.bi.rag.export.ExportService;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 对外暴露的 MCP 工具。查询工具以连接时携带的用户 token 访问 BuildingInspector；
 * 评定计算是写操作，还要求授权包含 bridge:write，并由后端再次校验网页端权限。
 */
@Component
public class BiMcpTools {

    private static final int MAX_BRIDGES = 30;
    private static final int DEFAULT_DISEASE_LIMIT = 100;
    private static final int MAX_IMAGES_PER_DISEASE = 2;

    private final BiApiClient biApiClient;
    private final BiTokenExchangeClient exchangeClient;
    private final ObjectMapper objectMapper;
    private final ExportService exportService;

    public BiMcpTools(BiApiClient biApiClient, BiTokenExchangeClient exchangeClient, ObjectMapper objectMapper,
                      ExportService exportService) {
        this.biApiClient = biApiClient;
        this.exchangeClient = exchangeClient;
        this.objectMapper = objectMapper;
        this.exportService = exportService;
    }

    @Tool(name = "whoami", description = "查看当前登录的 BuildingInspector 用户（用户 id、登录名、姓名、部门）以及本次授权的到期时间。")
    public ObjectNode whoami() {
        ObjectNode result = (ObjectNode) biApiClient.getData("/me").deepCopy();
        McpTokenContext.McpIdentity identity = McpTokenContext.get();
        if (identity.tokenExpiresAt() > 0) {
            result.put("authorizationExpiresAt", Instant.ofEpochSecond(identity.tokenExpiresAt())
                    .atZone(ZoneId.of("Asia/Shanghai")).toLocalDateTime().toString());
        }
        return result;
    }

    @Tool(name = "switch_account", description = "退出当前 BuildingInspector 账号（撤销本次授权）。仅在用户明确要求切换账号或退出登录时调用。"
            + "调用后下一次请求会要求重新登录，用户可在弹出的授权页输入其它账号。")
    public ObjectNode switchAccount() {
        McpTokenContext.McpIdentity identity = McpTokenContext.get();
        ObjectNode result = objectMapper.createObjectNode();
        if (identity.accessToken() == null) {
            result.put("revoked", false);
            result.put("message", "当前连接使用调试 token，无法在此退出；请修改客户端配置中的 Authorization。");
            return result;
        }
        exchangeClient.revoke(identity.accessToken());
        result.put("revoked", true);
        result.put("previousUser", identity.loginName());
        result.put("message", "已退出账号 " + identity.loginName() + "。接下来的请求会要求重新授权；"
                + "如果客户端没有自动弹出登录页，请在客户端的 MCP 设置里对该服务重新连接或重新认证。");
        return result;
    }

    @Tool(name = "search_bridges", description = "按桥梁名称关键字模糊查找桥梁，返回桥梁 id、名称、所属桥梁（分幅时）、路线编号。"
            + "其它工具需要 bridgeId 时先用本工具查到 id；结果过多时请让用户给出更精确的名称。")
    public ObjectNode searchBridges(@ToolParam(description = "桥梁名称关键字，例如：大湾1桥、长江大桥") String keyword) {
        JsonNode bridges = biApiClient.getData("/building/{name}", keyword);
        ArrayNode items = objectMapper.createArrayNode();
        for (JsonNode bridge : bridges) {
            if (items.size() >= MAX_BRIDGES) {
                break;
            }
            ObjectNode item = items.addObject();
            item.put("bridgeId", bridge.path("id").asLong());
            item.put("name", bridge.path("name").asText());
            putText(item, "parentName", bridge.path("parentName"));
            putText(item, "line", bridge.path("line"));
            item.put("isLeaf", "1".equals(bridge.path("isLeaf").asText()));
        }
        ObjectNode result = objectMapper.createObjectNode();
        result.put("total", bridges.size());
        result.put("returned", items.size());
        result.set("bridges", items);
        return result;
    }

    @Tool(name = "get_bridge_profile", description = "获取桥梁档案：基础数据、行政识别、技术指标（桥长、跨径、桥宽等）、"
            + "结构信息、档案资料、养护处治记录，以及桥梁正面和侧面照片链接。"
            + "档案里的技术状况等级是桥梁卡片上的记录。本次检测的评定等级和得分用 get_bridge_evaluation。"
            + "返回「该桥梁尚未建立档案」时告诉用户这座桥还没有建档，不要说接口失败。")
    public ObjectNode getBridgeProfile(@ToolParam(description = "桥梁 id，可通过 search_bridges 获得") Long bridgeId) {
        JsonNode data = biApiClient.getData("/building/id/{id}/property", bridgeId);
        JsonNode property = data.path("property");
        ObjectNode result = objectMapper.createObjectNode();
        result.put("bridgeId", bridgeId);
        result.put("name", property.path("name").asText());
        ObjectNode groups = result.putObject("properties");
        for (JsonNode group : property.path("children")) {
            ObjectNode fields = objectMapper.createObjectNode();
            flattenProperties(group.path("children"), "", fields);
            if (!fields.isEmpty()) {
                groups.set(group.path("name").asText(), fields);
            }
        }
        ObjectNode images = result.putObject("images");
        images.set("front", data.path("images").path("newfront"));
        images.set("side", data.path("images").path("newside"));
        return result;
    }

    @Tool(name = "get_structure_tree", description = "获取桥梁结构分解：结构（上部/下部/桥面系）→ 部位 → 构件类型，含结构分解上的权重和构件数量。"
            + "用于回答桥梁由哪些部件组成。部位得分、构件分数用 get_bridge_evaluation。")
    public ObjectNode getStructureTree(@ToolParam(description = "桥梁 id，可通过 search_bridges 获得") Long bridgeId) {
        JsonNode root = biApiClient.getData("/building/id/{id}/object", bridgeId);
        ObjectNode result = objectMapper.createObjectNode();
        result.put("bridgeId", bridgeId);
        result.put("name", root.path("name").asText());
        ArrayNode structures = result.putArray("structures");
        for (JsonNode structure : activeChildren(root)) {
            ObjectNode structureNode = structures.addObject();
            structureNode.put("name", structure.path("name").asText());
            structureNode.put("weight", structure.path("weight").asDouble());
            ArrayNode parts = structureNode.putArray("parts");
            for (JsonNode part : activeChildren(structure)) {
                ObjectNode partNode = parts.addObject();
                partNode.put("name", part.path("name").asText());
                partNode.put("weight", part.path("weight").asDouble());
                partNode.put("componentCount", part.path("count").asInt());
                ArrayNode types = partNode.putArray("componentTypes");
                for (JsonNode type : activeChildren(part)) {
                    types.add(type.path("name").asText());
                }
            }
        }
        return result;
    }

    @Tool(name = "get_bridge_evaluation", description = "查询桥梁评定得分的标准接口。读取已经保存的评定，不重新计算。"
            + "返回系统评定等级和得分、上部/下部/桥面系的等级和得分，以及各部位的等级、得分、权重、构件数量。"
            + "componentScores 只包含有病害且参与评定的构件编号和分数，没有病害的构件按满分处理，不在列表里。"
            + "问评定等级、系统得分、部位得分或构件分数时用本工具。"
            + "evaluated 为 false 表示该桥或该年还没有评定结果。使用叶子桥（分幅）的 id。")
    public ObjectNode getBridgeEvaluation(
            @ToolParam(description = "桥梁 id，使用 search_bridges 返回的叶子桥（分幅）") Long bridgeId,
            @ToolParam(description = "检测年份，例如 2025；不填则返回最近一次已保存的评定", required = false) Integer year) {
        JsonNode data = year == null
                ? biApiClient.getData("/building/id/{id}/evaluation", bridgeId)
                : biApiClient.getData("/building/id/{id}/evaluation?year={year}", bridgeId, year);
        return (ObjectNode) data.deepCopy();
    }

    @Tool(name = "list_my_projects", description = "列出当前用户参与的检测项目（检测、编写、审核、批准任一角色），返回项目 id、名称、年份、编号和起止日期。")
    public ObjectNode listMyProjects() {
        JsonNode data = biApiClient.getData("/project/mine");
        ObjectNode result = objectMapper.createObjectNode();
        result.put("userId", data.path("userId").asLong());
        ArrayNode projects = result.putArray("projects");
        for (JsonNode project : data.path("projects")) {
            ObjectNode item = projects.addObject();
            item.put("projectId", project.path("id").asLong());
            item.put("name", project.path("name").asText());
            item.put("year", project.path("year").asInt());
            putText(item, "code", project.path("code"));
            putText(item, "startDate", project.path("startDate"));
            putText(item, "endDate", project.path("endDate"));
        }
        return result;
    }

    @Tool(name = "list_department_projects", description = "查看部门项目列表，不查每座桥的进度。"
            + "返回 projectId、projectName、year、承担单位 deptName、所属单位 ownerDeptName。"
            + "管理员返回全部部门的项目，scope=all，可用 departmentName 只看某一个部门；其他用户只看本部门及直接上级部门。"
            + "项目名称是包含匹配。年份不填则不限年份。"
            + "选定项目后，用 projectId 调 list_project_progress 看提交和评定进度。")
    public ObjectNode listDepartmentProjects(
            @ToolParam(description = "项目年份，例如 2026。不填则不限年份", required = false) Integer year,
            @ToolParam(description = "项目名称关键字，包含即可，例如：临江", required = false) String projectName,
            @ToolParam(description = "部门名称关键字。管理员用来指定部门；其他用户只能填本部门或直接上级部门", required = false) String departmentName) {
        StringBuilder path = new StringBuilder("/project/department");
        List<Object> args = new java.util.ArrayList<>();
        appendQuery(path, args, "year", year);
        appendQuery(path, args, "projectName", blankToNull(projectName));
        appendQuery(path, args, "departmentName", blankToNull(departmentName));
        return (ObjectNode) biApiClient.getData(path.toString(), args.toArray()).deepCopy();
    }

    private static void appendQuery(StringBuilder path, List<Object> args, String name, Object value) {
        if (value == null) {
            return;
        }
        path.append(path.indexOf("?") >= 0 ? '&' : '?').append(name).append("={").append(name).append('}');
        args.add(value);
    }

    private static String blankToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    @Tool(name = "list_project_tasks", description = "列出某个项目下的检测任务，每个任务对应一座桥，返回任务 id、桥梁 id、桥梁名称和任务状态。")
    public ObjectNode listProjectTasks(@ToolParam(description = "项目 id，可通过 list_my_projects 获得") Long projectId) {
        JsonNode data = biApiClient.getData("/project/{id}/task", projectId);
        ObjectNode result = objectMapper.createObjectNode();
        result.put("projectId", projectId);
        ArrayNode tasks = result.putArray("tasks");
        for (JsonNode task : data.path("tasks")) {
            ObjectNode item = tasks.addObject();
            item.put("taskId", task.path("id").asLong());
            item.put("bridgeId", task.path("buildingId").asLong());
            item.put("bridgeName", task.path("building").path("name").asText());
            putText(item, "parentName", task.path("building").path("parentName"));
            putText(item, "status", task.path("status"));
            if (!result.has("projectName")) {
                result.put("projectName", task.path("project").path("name").asText());
                result.put("year", task.path("project").path("year").asInt());
            }
        }
        return result;
    }

    @Tool(name = "list_project_progress", description = "查询一个项目的进度：每座桥是否已提交检测数据、是否已评定，以及已评定的系统等级和得分。"
            + "调用前必须先有项目名称或 projectId。没有时先用 list_department_projects，不要空着调用。"
            + "普通账号的范围是部门业务：承担单位或所属单位是用户所在部门，或是该部门的直接上级。"
            + "管理员账号不受所属部门限制，可查全部项目；项目 id 来自 list_department_projects。"
            + "不填年份时按今年查。返回 chooseProject 为 true 时有多个相符项目，先让用户选定，再用 projectId 重查，不要自己挑。"
            + "submitted 为 true 表示检测数据已上传。未评定时看 submitted：false 是还没提交，true 是已提交但还没评定。"
            + "返回的 bridgeId 和 year 可继续用于 get_bridge_evaluation、query_diseases、get_bridge_profile、get_structure_tree。")
    public ObjectNode listProjectProgress(
            @ToolParam(description = "项目名称。用户还没说时不要调用本工具", required = false) String projectName,
            @ToolParam(description = "项目年份，例如 2026。不填则查今年", required = false) Integer year,
            @ToolParam(description = "用户选定后的项目 id。有这个 id 时按它查询，不再按名称搜索", required = false) Long projectId) {
        String name = projectName == null ? "" : projectName.trim();
        if (projectId == null && name.isEmpty()) {
            throw new IllegalArgumentException("先向用户询问项目名称，确认后再按部门业务查询进度");
        }
        JsonNode data;
        if (projectId != null && year != null) {
            data = biApiClient.getData("/project/progress?year={year}&projectId={projectId}", year, projectId);
        } else if (projectId != null) {
            data = biApiClient.getData("/project/progress?projectId={projectId}", projectId);
        } else if (year != null) {
            data = biApiClient.getData("/project/progress?year={year}&projectName={projectName}", year, name);
        } else {
            data = biApiClient.getData("/project/progress?projectName={projectName}", name);
        }
        return (ObjectNode) data.deepCopy();
    }

    @Tool(name = "calculate_bridge_evaluation", description = "计算一座桥梁的技术状况评定（写操作）。"
            + "必须先用 list_project_progress 确认该桥 submitted=true 且 evaluated=false，并把桥名、taskId 复述给用户确认后再调用。"
            + "服务端按网页任务页的评定流程，由任务解析桥幅和结构根节点，必要时先修正权重并锁定，再计算评定。"
            + "taskId 必填，来自 list_project_progress 的 bridges[].taskId；bridgeId 可选，用于校验任务归属。"
            + "返回 taskId、bridgeId、bridgeName、year、evaluated、overall.systemLevel、overall.systemScore 和 message。"
            + "计算后用 get_bridge_evaluation（带 year）读取系统等级、得分和部位分数，再用 list_project_progress 刷新进度。"
            + "evaluated 仍为 false 时按 message 说明原因，不要写成 0 分。没有 bridge:write 授权时会返回明确错误，不要假装成功。")
    public ObjectNode calculateBridgeEvaluation(
            @ToolParam(description = "任务 id，来自 list_project_progress 的 bridges[].taskId") Long taskId,
            @ToolParam(description = "桥梁 id，来自 bridges[].bridgeId，用于校验任务归属", required = false) Long bridgeId) {
        requireWriteScope("计算桥梁评定");
        ObjectNode body = objectMapper.createObjectNode();
        body.put("taskId", taskId);
        if (bridgeId != null) {
            body.put("bridgeId", bridgeId);
        }
        return (ObjectNode) biApiClient.postData("/building/evaluation/calculate", body).deepCopy();
    }

    @Tool(name = "calculate_project_evaluations", description = "批量补算一个项目下未评定的桥（写操作）。"
            + "只处理还没有保存评定记录的桥；onlySubmitted=true（默认）时跳过未提交检测数据的桥。"
            + "调用前必须把候选桥列表复述给用户确认，不能未经确认直接批量计算。"
            + "单座失败不阻断其它桥，返回 successes、failures、skippedEvaluated、skippedUnsubmitted 和 summary。"
            + "完成后用 list_project_progress 刷新 complete 和 byLevel。没有 bridge:write 授权时会返回明确错误。")
    public ObjectNode calculateProjectEvaluations(
            @ToolParam(description = "项目 id，来自 list_project_progress 的 projects[].projectId") Long projectId,
            @ToolParam(description = "只计算这些任务 id，可选；不填表示项目下全部未评定", required = false) List<Long> taskIds,
            @ToolParam(description = "只计算这些桥梁 id，可选", required = false) List<Long> bridgeIds,
            @ToolParam(description = "是否跳过未提交检测数据的桥，默认 true", required = false) Boolean onlySubmitted) {
        requireWriteScope("批量补算项目评定");
        ObjectNode body = objectMapper.createObjectNode();
        body.put("projectId", projectId);
        if (taskIds != null && !taskIds.isEmpty()) {
            ArrayNode ids = body.putArray("taskIds");
            for (Long id : taskIds) {
                ids.add(id);
            }
        }
        if (bridgeIds != null && !bridgeIds.isEmpty()) {
            ArrayNode ids = body.putArray("bridgeIds");
            for (Long id : bridgeIds) {
                ids.add(id);
            }
        }
        body.put("onlySubmitted", onlySubmitted == null || onlySubmitted);
        return (ObjectNode) biApiClient.postData("/building/evaluation/calculate-project", body).deepCopy();
    }

    private void requireWriteScope(String action) {
        McpTokenContext.McpIdentity identity = McpTokenContext.get();
        if (identity == null) {
            throw new IllegalStateException("当前 MCP 请求未通过授权，请重新登录");
        }
        if (!identity.hasScope("bridge:write")) {
            throw new IllegalStateException("当前授权只有查询权限，不能" + action
                    + "。请在 AI 客户端中重新授权，并允许 bridge:write（写操作）权限。");
        }
    }

    // ---------- 单桥检测报告 ----------

    @Tool(name = "list_report_templates", description = "列出可用的二级单桥检测报告模板（二级梁桥 / 二级拱桥）。"
            + "返回 templates 数组，每项含 templateId、name、bridgeKind（beam/arch）、level 和 fillKind。"
            + "只用 fillKind 为 fill_single_beam 或 fill_single_arch 的模板。一级梁桥 fill_single_beam_level1 不返回、不要选用。"
            + "创建报告前先用本工具让用户在二级梁桥和二级拱桥之间选定。")
    public ObjectNode listReportTemplates(
            @ToolParam(description = "按模板名中的桥型过滤：beam 梁桥 / arch 拱桥；不填返回全部二级单桥模板", required = false) String bridgeKind,
            @ToolParam(description = "保留参数。本工具只返回二级模板，传入 1 时结果为空", required = false) Integer level) {
        JsonNode data;
        if (bridgeKind != null && !bridgeKind.isBlank() && level != null) {
            data = biApiClient.getData("/report/templates?bridgeKind={bridgeKind}&level={level}", bridgeKind, level);
        } else if (bridgeKind != null && !bridgeKind.isBlank()) {
            data = biApiClient.getData("/report/templates?bridgeKind={bridgeKind}", bridgeKind);
        } else if (level != null) {
            data = biApiClient.getData("/report/templates?level={level}", level);
        } else {
            data = biApiClient.getData("/report/templates");
        }
        // BI 返回数组；MCP 工具统一包成对象，避免 ArrayNode 强转 ObjectNode 失败。一级梁桥不交给代理选用。
        ObjectNode result = objectMapper.createObjectNode();
        ArrayNode templates = result.putArray("templates");
        if (data != null && data.isArray()) {
            for (JsonNode item : data) {
                if (isLevel1BeamTemplate(item)) {
                    continue;
                }
                templates.add(item);
            }
        }
        return result;
    }

    private static boolean isLevel1BeamTemplate(JsonNode item) {
        if (item == null) {
            return false;
        }
        if ("fill_single_beam_level1".equals(item.path("fillKind").asText())) {
            return true;
        }
        return item.path("level").asInt(-1) == 1;
    }

    @Tool(name = "resolve_report_users", description = "解析项目下的可选审核人/批准人。"
            + "返回 users 列表（userId、loginName、userName）；命中 preferredLoginName 时给出 defaultReviewerId / defaultApproverId，"
            + "未命中时 defaults 为空并附 message，此时必须让用户从 users 中选定，不要自己猜。")
    public ObjectNode resolveReportUsers(
            @ToolParam(description = "项目 id，可通过 list_my_projects 获得") Long projectId,
            @ToolParam(description = "期望的默认登录名。不填则使用业务系统配置；都没有时不给默认审核人", required = false) String preferredLoginName) {
        if (preferredLoginName == null || preferredLoginName.isBlank()) {
            return (ObjectNode) biApiClient.getData("/report/resolveUsers?projectId={projectId}", projectId).deepCopy();
        }
        return (ObjectNode) biApiClient.getData(
                "/report/resolveUsers?projectId={projectId}&preferredLoginName={preferredLoginName}",
                projectId, preferredLoginName).deepCopy();
    }

    @Tool(name = "create_single_bridge_report", description = "创建单桥检测报告（写操作）。"
            + "需要 bridge:write 授权和网页端 biz:report:add 权限。taskId 与 bridgeId 二选一；"
            + "用 bridgeId 时该桥在项目下必须唯一对应一个任务，否则报错并要求改用 taskId。"
            + "审核人、批准人必须来自 resolve_report_users 返回的 users。"
            + "返回 reportId、fillPath、fillTitle 等；fillPath 需要在 BuildingInspector 网页打开继续填报，本工具不生成 Word 文档。")
    public ObjectNode createSingleBridgeReport(
            @ToolParam(description = "报告名称") String name,
            @ToolParam(description = "项目 id") Long projectId,
            @ToolParam(description = "检测任务 id，可通过 list_project_tasks 获得；与 bridgeId 二选一", required = false) Long taskId,
            @ToolParam(description = "桥梁 id；与 taskId 二选一，该桥在项目下必须唯一对应一个任务", required = false) Long bridgeId,
            @ToolParam(description = "报告模板 id，可通过 list_report_templates 获得") Long reportTemplateId,
            @ToolParam(description = "审核人用户 id，可通过 resolve_report_users 获得") Long reviewerId,
            @ToolParam(description = "批准人用户 id，可通过 resolve_report_users 获得") Long approverId) {
        requireWriteScope("创建单桥检测报告");
        ObjectNode body = objectMapper.createObjectNode();
        body.put("name", name);
        body.put("projectId", projectId);
        if (taskId != null) {
            body.put("taskId", taskId);
        }
        if (bridgeId != null) {
            body.put("bridgeId", bridgeId);
        }
        body.put("reportTemplateId", reportTemplateId);
        body.put("reviewerId", reviewerId);
        body.put("approverId", approverId);
        return (ObjectNode) biApiClient.postData("/report/createSingle", body).deepCopy();
    }

    @Tool(name = "get_report", description = "读取报告基本信息：模板、任务/桥、填报入口（fillPath / fillTitle）、"
            + "审核人批准人，templateLevel（报告模板类别，不是桥的属性），"
            + "以及已保存的重点病害选择（focusDiseases，构件与病害类型粒度）。")
    public ObjectNode getReport(@ToolParam(description = "报告 id") Long reportId) {
        return (ObjectNode) biApiClient.getData("/report/{reportId}", reportId).deepCopy();
    }

    @Tool(name = "list_focus_disease_candidates", description = "列出单桥报告任务下可选为重点关注病害的病害明细："
            + "diseaseId、构件、病害类型、标度、位置、描述。口径与网页填报页 4.1.6 的病害选择器一致。"
            + "让用户确认后再调用 set_report_focus_diseases 写入。")
    public ObjectNode listFocusDiseaseCandidates(
            @ToolParam(description = "报告 id") Long reportId,
            @ToolParam(description = "最低标度（1-5），只返回标度大于等于该值的病害", required = false) Integer minLevel) {
        if (minLevel != null) {
            return (ObjectNode) biApiClient.getData("/report/{reportId}/focusDiseaseCandidates?minLevel={minLevel}",
                    reportId, minLevel).deepCopy();
        }
        return (ObjectNode) biApiClient.getData("/report/{reportId}/focusDiseaseCandidates", reportId).deepCopy();
    }

    @Tool(name = "set_report_focus_diseases", description = "把用户确认的重点关注病害写入报告（写操作）。"
            + "需要 bridge:write 授权和网页端 biz:report:edit 权限。存储字段与网页填报页 4.1.6 相同，"
            + "网页打开填报页能看到已选，后续生成 Word 能读到。注意网页存储粒度为构件+病害类型："
            + "选中一条病害会勾选其所在构件的对应病害类型组合。返回已保存条数与摘要。")
    public ObjectNode setReportFocusDiseases(
            @ToolParam(description = "报告 id") Long reportId,
            @ToolParam(description = "重点关注病害的 diseaseId 列表，来自 list_focus_disease_candidates") List<Long> diseaseIds) {
        requireWriteScope("填写重点关注病害");
        ObjectNode body = objectMapper.createObjectNode();
        ArrayNode ids = body.putArray("diseaseIds");
        if (diseaseIds != null) {
            diseaseIds.forEach(ids::add);
        }
        return (ObjectNode) biApiClient.postData("/report/" + reportId + "/focusDiseases", body).deepCopy();
    }

    @Tool(name = "query_diseases", description = "查询某座桥的病害，可按项目年份、最低标度和构件名称筛选。"
            + "year 是病害所属项目的年份，不是病害自己的日期；不填则返回全部。"
            + "每条明细都有 year，没有项目年份时为 null。"
            + "summary.byYear 只统计有项目年份的条数，summary.unknownYear 是没有项目年份的条数。"
            + "做跨年对比时只使用 summary.byYear 里出现的年份，没有出现的年份不要下结论。"
            + "传了 year 却得到 0 条时，阅读 message 和 bridgeYears：这一年项目下没有病害，不要把其他年份或未知年份说成这一年是 0。"
            + "message 为「这座桥没有病害记录」时，桥存在，只是没有病害。message 为「未找到指定的桥梁」时桥不存在，不要说成没有病害。"
            + "只要条数和分布时传 summaryOnly=true，这时不返回明细，summary 仍覆盖全部命中记录；看到 summaryOnly 为 true 时不要因为 total 大于 returned 再把全量拉回来。"
            + "要清单、逐条对比或出图时不要传 summaryOnly。"
            + "返回汇总（按标度、发展趋势、构件、项目年份统计）和病害明细（年份、构件、位置、类型、标度/最大标度、数量、描述、发展趋势、成因、维修建议、图片）。"
            + "deductPoints 是单条病害按《公路桥梁技术状况评定标准》表4.1.1用标度和最大标度计算的扣分，不读取病害上保存的扣分字段。"
            + "桥梁评定等级和得分用 get_bridge_evaluation。")
    public ObjectNode queryDiseases(
            @ToolParam(description = "桥梁 id，可通过 search_bridges 获得") Long bridgeId,
            @ToolParam(description = "项目年份，例如 2025。不填返回全部。这一年没有数据时看 message 和 bridgeYears，不要当成每一年都是 0", required = false) Integer year,
            @ToolParam(description = "最低标度（1-5），只返回标度大于等于该值的病害", required = false) Integer minLevel,
            @ToolParam(description = "构件名称关键字，例如：主梁、支座、伸缩缝", required = false) String componentKeyword,
            @ToolParam(description = "最多返回多少条明细，默认 100。summaryOnly 为 true 时忽略", required = false) Integer limit,
            @ToolParam(description = "只要汇总、不要明细时传 true。响应里 summaryOnly 为 true，diseases 为空，summary.returned 为 0。summary 仍是全部命中记录的计数。用户要清单、逐条对比或出图时不要传", required = false) Boolean summaryOnly) {
        JsonNode diseases;
        try {
            diseases = year == null
                    ? biApiClient.getData("/building/{id}/disease", bridgeId)
                    : biApiClient.getData("/building/{id}/disease?year={year}", bridgeId, year);
        } catch (IllegalStateException e) {
            if (isMissingBridge(e)) {
                return missingBridge(bridgeId, year);
            }
            throw e;
        }
        boolean countsOnly = Boolean.TRUE.equals(summaryOnly);
        int maxItems = countsOnly ? 0 : (limit == null || limit <= 0 ? DEFAULT_DISEASE_LIMIT : limit);

        Map<String, Integer> byLevel = new TreeMap<>();
        Map<String, Integer> byTrend = new TreeMap<>();
        Map<String, Integer> byComponent = new TreeMap<>();
        Map<String, Integer> byYear = new TreeMap<>();
        ArrayNode items = objectMapper.createArrayNode();
        int matched = 0;
        int unknownYear = 0;
        for (JsonNode disease : diseases) {
            int level = disease.path("level").asInt();
            String component = disease.path("biObjectName").asText("");
            if (minLevel != null && level < minLevel) {
                continue;
            }
            if (componentKeyword != null && !componentKeyword.isBlank() && !component.contains(componentKeyword)) {
                continue;
            }
            matched++;
            byLevel.merge(String.valueOf(level), 1, Integer::sum);
            byTrend.merge(disease.path("developmentTrend").asText("未填写"), 1, Integer::sum);
            byComponent.merge(component, 1, Integer::sum);
            if (disease.path("year").isNumber()) {
                byYear.merge(disease.path("year").asText(), 1, Integer::sum);
            } else if (year != null) {
                byYear.merge(String.valueOf(year), 1, Integer::sum);
            } else {
                unknownYear++;
            }
            if (items.size() < maxItems) {
                items.add(toDiseaseItem(disease, year));
            }
        }

        ObjectNode result = objectMapper.createObjectNode();
        result.put("bridgeId", bridgeId);
        if (year != null) {
            result.put("year", year);
        }
        if (countsOnly) {
            result.put("summaryOnly", true);
        }
        ObjectNode summary = result.putObject("summary");
        summary.put("total", matched);
        summary.put("returned", items.size());
        summary.set("byLevel", objectMapper.valueToTree(byLevel));
        summary.set("byDevelopmentTrend", objectMapper.valueToTree(byTrend));
        summary.set("byComponent", objectMapper.valueToTree(byComponent));
        summary.set("byYear", objectMapper.valueToTree(byYear));
        summary.put("unknownYear", unknownYear);
        boolean unfiltered = minLevel == null && (componentKeyword == null || componentKeyword.isBlank());
        if (year != null && matched == 0 && unfiltered) {
            JsonNode distribution;
            try {
                distribution = biApiClient.getData("/building/{id}/disease/years", bridgeId);
            } catch (IllegalStateException e) {
                if (isMissingBridge(e)) {
                    return missingBridge(bridgeId, year);
                }
                throw e;
            }
            result.set("bridgeYears", distribution);
            result.put("message", DiseaseYearMessages.whenYearMisses(
                    year,
                    distribution.path("total").asInt(0),
                    distribution.path("unknownYear").asInt(0),
                    readYearCounts(distribution.path("byYear"))));
        } else {
            String note = DiseaseYearMessages.whenYearUnknown(unknownYear, !byYear.isEmpty());
            if (note != null) {
                result.put("message", note);
            } else if (matched == 0 && unfiltered) {
                result.put("message", DiseaseYearMessages.NO_DISEASE_RECORDS);
            }
        }
        result.set("diseases", items);
        return result;
    }

    @Tool(name = "match_disease_cause", description = "按《桥梁病害成因分析与处治建议》知识库分析成因和处治建议，返回条目原文。"
            + "两种用法不要混成一次调用："
            + "1. 用户指定一条病害时只传 diseaseId（来自 query_diseases 的 diseases[].diseaseId）。"
            + "可同时传 taskId 或 bridgeId，仅用于核对这条病害是否属于该任务、该桥，核对失败就不要改分析别的病害。"
            + "2. 用户说某个任务、某座桥下的病害时传 taskId（来自 list_project_tasks）。任务已经对应一座桥；"
            + "用户同时点了桥名时再传 bridgeId 核对。只有桥、没有任务时传 bridgeId，并尽量带 year，避免把各年病害混在一起。"
            + "没有这三个 id 时不要调用，先用 query_diseases、list_project_tasks 或 search_bridges 定位，不要编造 id。"
            + "任务或桥梁范围内，同一构件、同一病害类型只分析标度最高的一条，按标度从高到低最多 8 组。"
            + "minLevel 只在这种范围查询时生效。truncated 为 true 时让用户缩小范围或改传 diseaseId，不要自行把剩余病害逐条循环调完。"
            + "cause、suggestion 是知识库原文，必须引用，不要改写。recordedCause、recordedRepairRecommendation 是病害记录上已填写的内容，分开说明。"
            + "status 为 MATCHED 时引用原文。NO_MATCH 时不要编造；nearbyEntries 只是条目索引，其中 component 是知识库部件名。"
            + "若索引里有更贴切的条目，用同一个 diseaseId 加上 entryId 再调一次取原文。outsideRoute 为 true 时要告诉用户这条不在该构件的常规路由里。"
            + "UNSUPPORTED 或 FAILED 时按 reason 说明，不要补写成因或处治建议。")
    public ObjectNode matchDiseaseCause(
            @ToolParam(description = "一条病害的 id，来自 query_diseases 的 diseases[].diseaseId。用户指定某一条时必填", required = false) Long diseaseId,
            @ToolParam(description = "检测任务 id，来自 list_project_tasks 的 tasks[].taskId。用户说某个任务下的病害时填写", required = false) Long taskId,
            @ToolParam(description = "桥梁 id，来自 search_bridges。与 taskId 一起传时只做核对；没有任务、只说了某座桥时单独传", required = false) Long bridgeId,
            @ToolParam(description = "检测年份，例如 2026。只按桥查询时尽量填写，避免混入其他年份", required = false) Integer year,
            @ToolParam(description = "最低标度 1-5。只在任务或桥梁范围生效，低于该标度的病害不分析", required = false) Integer minLevel,
            @ToolParam(description = "知识库条目 id，来自上一次返回的 nearbyEntries[].id。必须和 diseaseId 一起传，用于改取该条原文", required = false) String entryId) {
        if (diseaseId == null && taskId == null && bridgeId == null) {
            return argumentError("需要指定一条病害 diseaseId，或一个任务 taskId，或一座桥 bridgeId。"
                    + "用户只给了名称时，先用 query_diseases、list_project_tasks 或 search_bridges 拿到 id，不要编造。");
        }
        String chosen = entryId == null ? "" : entryId.trim();
        if (!chosen.isEmpty() && diseaseId == null) {
            return argumentError("指定知识库条目 entryId 时必须同时提供 diseaseId，一次只取一条病害的原文。");
        }
        ObjectNode body = objectMapper.createObjectNode();
        if (diseaseId != null) {
            body.put("diseaseId", diseaseId);
        }
        if (taskId != null) {
            body.put("taskId", taskId);
        }
        if (bridgeId != null) {
            body.put("bridgeId", bridgeId);
        }
        if (year != null) {
            body.put("year", year);
        }
        if (minLevel != null) {
            body.put("minLevel", minLevel);
        }
        if (!chosen.isEmpty()) {
            body.put("entryId", chosen);
        }
        return (ObjectNode) biApiClient.postData("/disease/cause-match", body).deepCopy();
    }

    @Tool(name = "export_project_diseases_excel",
            description = "把指定项目的病害合并导出为一个 Excel 文件（每行一条病害，照片列为可点击链接）。"
                    + "projectId 必填。bridgeIds 可选，来自 list_project_tasks 的 bridgeId。"
                    + "不传 bridgeIds 时导出该项目全部任务。传了则只导出这些桥在该项目中的任务，仍然是一个文件。"
                    + "有桥不在该项目中时不会生成文件，按错误说明告诉用户，不要改到其他项目再导。"
                    + "生成成功返回 downloadUrl（限时有效），必须把该链接以可点击形式回复给用户，并告知有效期。"
                    + "账号要有病害导出权限。项目成员可以导出；项目的承担单位或所属单位是本人部门或直接上级部门时也可以。管理员可以导出全部项目。")
    public ObjectNode exportProjectDiseasesExcel(
            @ToolParam(description = "项目 id，可通过 list_my_projects 获得") Long projectId,
            @ToolParam(description = "只导出这些桥。桥梁 id 来自 list_project_tasks，须属于该项目。不传则导出项目全部任务", required = false) List<Long> bridgeIds) {
        if (projectId == null) {
            return argumentError("projectId 不能为空");
        }
        List<Long> selectedBridgeIds = distinctIds(bridgeIds);
        McpTokenContext.McpIdentity identity = McpTokenContext.get();
        if (identity == null || identity.loginName() == null || identity.loginName().isBlank()) {
            throw new IllegalStateException("当前 MCP 请求未通过授权，请重新登录");
        }

        String fileId = exportService.newFileId();
        Path target = exportService.xlsxPath(fileId);
        BiApiClient.BinaryDownload download;
        try {
            download = selectedBridgeIds.isEmpty()
                    ? biApiClient.downloadBinary("/project/{projectId}/diseases/export", target, projectId)
                    : biApiClient.downloadBinary(
                            "/project/{projectId}/diseases/export?bridgeIds={bridgeIds}",
                            target, projectId, joinIds(selectedBridgeIds));
        } catch (BiApiClient.BiExportException e) {
            exportService.delete(fileId);
            String biMessage = e.getBiMessage();
            if (biMessage != null && biMessage.contains("没有检测任务")) {
                return exportError("NO_TASKS", biMessage);
            }
            return exportError("EXPORT_FAILED", biMessage == null || biMessage.isBlank() ? e.getDetail() : biMessage);
        } catch (RuntimeException e) {
            exportService.delete(fileId);
            // HTTP 401 等既有 BiApiClient 异常保持原样抛出
            throw e;
        }

        String fileName = download.fileName() == null || download.fileName().isBlank()
                ? exportService.fallbackFileName(projectId) : download.fileName();
        ExportService.ExportTicket ticket;
        try {
            ticket = exportService.register(fileId, identity.loginName(), fileName);
        } catch (IOException e) {
            exportService.delete(fileId);
            throw new IllegalStateException("保存导出文件失败：" + e.getMessage(), e);
        }

        ObjectNode result = objectMapper.createObjectNode();
        result.put("projectId", projectId);
        if (!selectedBridgeIds.isEmpty()) {
            ArrayNode exportedBridges = result.putArray("bridgeIds");
            selectedBridgeIds.forEach(exportedBridges::add);
        }
        result.put("fileName", fileName);
        result.put("fileSizeBytes", download.size());
        result.put("downloadUrl", ticket.downloadUrl());
        result.put("expiresAt", ticket.expiresAt());
        result.put("expireHours", ticket.expireHours());
        String scope = selectedBridgeIds.isEmpty()
                ? "已导出该项目全部任务的病害"
                : "已导出该项目中指定的 " + selectedBridgeIds.size() + " 座桥";
        result.put("message", scope + "，链接" + ticket.expireHours() + "小时内有效");
        return result;
    }

    private static List<Long> distinctIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        java.util.LinkedHashSet<Long> distinct = new java.util.LinkedHashSet<>();
        for (Long id : ids) {
            if (id != null) {
                distinct.add(id);
            }
        }
        return new java.util.ArrayList<>(distinct);
    }

    private static String joinIds(List<Long> ids) {
        StringBuilder text = new StringBuilder();
        for (Long id : ids) {
            if (text.length() > 0) {
                text.append(',');
            }
            text.append(id);
        }
        return text.toString();
    }

    private ObjectNode exportError(String error, String description) {
        ObjectNode result = objectMapper.createObjectNode();
        result.put("error", error);
        result.put("error_description", description == null ? "" : description);
        return result;
    }

    private ObjectNode missingBridge(Long bridgeId, Integer year) {
        ObjectNode result = objectMapper.createObjectNode();
        result.put("bridgeId", bridgeId);
        if (year != null) {
            result.put("year", year);
        }
        result.put("message", DiseaseYearMessages.BRIDGE_NOT_FOUND);
        return result;
    }

    private static boolean isMissingBridge(IllegalStateException exception) {
        String message = exception.getMessage();
        return message != null && message.contains(DiseaseYearMessages.BRIDGE_NOT_FOUND);
    }

    private Map<String, Integer> readYearCounts(JsonNode byYear) {
        Map<String, Integer> counts = new TreeMap<>();
        if (byYear != null && byYear.isObject()) {
            byYear.fields().forEachRemaining(entry -> {
                if (entry.getValue().isNumber()) {
                    counts.put(entry.getKey(), entry.getValue().asInt());
                }
            });
        }
        return counts;
    }

    private ObjectNode toDiseaseItem(JsonNode disease, Integer requestedYear) {
        ObjectNode item = objectMapper.createObjectNode();
        item.put("diseaseId", disease.path("id").asLong());
        if (disease.path("year").isNumber()) {
            item.put("year", disease.path("year").asInt());
        } else if (requestedYear != null) {
            item.put("year", requestedYear);
        } else {
            item.putNull("year");
        }
        item.put("component", disease.path("biObjectName").asText());
        putText(item, "position", disease.path("position"));
        item.put("type", disease.path("diseaseType").path("name").asText(disease.path("type").asText()));
        int level = disease.path("level").asInt();
        int maxScale = disease.path("diseaseType").path("maxScale").asInt();
        item.put("level", level);
        item.put("maxScale", maxScale);
        Integer deductPoints = deductPoints(maxScale, level);
        if (deductPoints != null) {
            item.put("deductPoints", deductPoints);
        }
        item.put("quantity", disease.path("quantity").asInt());
        putText(item, "description", disease.path("description"));
        putText(item, "nature", disease.path("nature"));
        putText(item, "developmentTrend", disease.path("developmentTrend"));
        putText(item, "cause", disease.path("cause"));
        putText(item, "repairRecommendation", disease.path("repairRecommendation"));
        JsonNode images = disease.path("images");
        item.put("imageCount", images.size());
        ArrayNode imageSample = item.putArray("images");
        for (int i = 0; i < images.size() && i < MAX_IMAGES_PER_DISEASE; i++) {
            imageSample.add(images.get(i).asText());
        }
        return item;
    }

    /** 表 4.1.1。标度或最大标度不在表内时返回 null，不把库里的 0 当成扣分。 */
    static Integer deductPoints(int maxScale, int level) {
        return switch (maxScale) {
            case 3 -> switch (level) {
                case 1 -> 0;
                case 2 -> 20;
                case 3 -> 35;
                default -> null;
            };
            case 4 -> switch (level) {
                case 1 -> 0;
                case 2 -> 25;
                case 3 -> 40;
                case 4 -> 50;
                default -> null;
            };
            case 5 -> switch (level) {
                case 1 -> 0;
                case 2 -> 35;
                case 3 -> 45;
                case 4 -> 60;
                case 5 -> 100;
                default -> null;
            };
            default -> null;
        };
    }

    private void flattenProperties(JsonNode nodes, String prefix, ObjectNode target) {
        for (JsonNode node : nodes) {
            String name = prefix + node.path("name").asText();
            JsonNode children = node.path("children");
            if (children.isArray() && !children.isEmpty()) {
                flattenProperties(children, name + "/", target);
            } else {
                putText(target, name, node.path("value"));
            }
        }
    }

    private Iterable<JsonNode> activeChildren(JsonNode node) {
        ArrayNode active = objectMapper.createArrayNode();
        for (JsonNode child : node.path("children")) {
            if ("0".equals(child.path("delFlag").asText("0"))) {
                active.add(child);
            }
        }
        return active;
    }

    private ObjectNode argumentError(String message) {
        ObjectNode result = objectMapper.createObjectNode();
        result.put("error", "INVALID_ARGUMENT");
        result.put("error_description", message);
        return result;
    }

    private static void putText(ObjectNode target, String field, JsonNode value) {
        if (value != null && !value.isNull() && !value.isMissingNode() && !value.asText().isBlank()) {
            target.put(field, value.asText());
        }
    }
}

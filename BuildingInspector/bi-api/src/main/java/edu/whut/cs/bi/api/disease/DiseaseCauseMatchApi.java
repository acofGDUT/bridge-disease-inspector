package edu.whut.cs.bi.api.disease;

import edu.whut.cs.bi.biz.domain.Building;
import edu.whut.cs.bi.biz.domain.Disease;
import edu.whut.cs.bi.biz.domain.Task;
import edu.whut.cs.bi.biz.domain.vo.DiseaseCauseAnalysis;
import edu.whut.cs.bi.biz.domain.vo.DiseaseCauseMatch;
import edu.whut.cs.bi.biz.mapper.DiseaseMapper;
import edu.whut.cs.bi.biz.service.IBuildingService;
import edu.whut.cs.bi.biz.service.IDiseaseCauseMatchService;
import edu.whut.cs.bi.biz.service.ITaskService;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 供 MCP 调用的成因匹配。一条病害直接分析；任务或桥梁按构件和病害类型分组，每组只分析标度最高的一条。
 */
@Service
public class DiseaseCauseMatchApi {

    static final int MAX_GROUPS = 8;

    private static final String QUOTE_HINT = "cause 和 suggestion 是知识库原文，不要改写。"
            + "recordedCause、recordedRepairRecommendation 是病害记录里已经填写的内容，分开说明。"
            + "NO_MATCH 时不要编造成因，可从 nearbyEntries 选一条，用同一个 diseaseId 加上 entryId 再查原文。"
            + "outsideRoute 为 true 时，该条目不在此构件的常规路由中，回答时要说明。";

    private final DiseaseMapper diseaseMapper;
    private final ITaskService taskService;
    private final IBuildingService buildingService;
    private final IDiseaseCauseMatchService diseaseCauseMatchService;

    public DiseaseCauseMatchApi(DiseaseMapper diseaseMapper, ITaskService taskService,
                                IBuildingService buildingService, IDiseaseCauseMatchService diseaseCauseMatchService) {
        this.diseaseMapper = diseaseMapper;
        this.taskService = taskService;
        this.buildingService = buildingService;
        this.diseaseCauseMatchService = diseaseCauseMatchService;
    }

    public Map<String, Object> match(DiseaseCauseMatchRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("参数不能为空");
        }
        Long diseaseId = positive(request.getDiseaseId(), "diseaseId");
        Long taskId = positive(request.getTaskId(), "taskId");
        Long bridgeId = positive(request.getBridgeId(), "bridgeId");
        Integer year = request.getYear();
        Integer minLevel = request.getMinLevel();
        String entryId = request.getEntryId() == null ? "" : request.getEntryId().trim();
        if (year != null && (year < 1990 || year > 2100)) {
            throw new IllegalArgumentException("year 无效");
        }
        if (minLevel != null && (minLevel < 1 || minLevel > 5)) {
            throw new IllegalArgumentException("minLevel 只能是 1 到 5");
        }
        if (!entryId.isEmpty() && entryId.length() > 80) {
            throw new IllegalArgumentException("entryId 无效");
        }
        if (diseaseId == null && taskId == null && bridgeId == null) {
            throw new IllegalArgumentException("需要 diseaseId，或 taskId，或 bridgeId");
        }
        if (!entryId.isEmpty() && diseaseId == null) {
            throw new IllegalArgumentException("指定知识库条目时必须同时提供 diseaseId");
        }
        if (diseaseId != null) {
            return matchOne(diseaseId, taskId, bridgeId, entryId);
        }
        return matchScope(taskId, bridgeId, year, minLevel);
    }

    private Map<String, Object> matchOne(Long diseaseId, Long taskId, Long bridgeId, String entryId) {
        Disease disease = diseaseMapper.selectDiseaseById(diseaseId);
        if (disease == null) {
            throw new IllegalArgumentException("未找到病害，id=" + diseaseId);
        }
        if (taskId != null) {
            Task task = taskService.selectTaskById(taskId);
            if (task == null) {
                throw new IllegalArgumentException("未找到任务，id=" + taskId);
            }
            if (!Objects.equals(task.getProjectId(), disease.getProjectId())
                    || !Objects.equals(task.getBuildingId(), disease.getBuildingId())) {
                throw new IllegalArgumentException("该病害不属于这个任务");
            }
            if (bridgeId != null && !bridgeId.equals(task.getBuildingId())) {
                throw new IllegalArgumentException("任务和桥梁不一致");
            }
        }
        if (bridgeId != null && !bridgeId.equals(disease.getBuildingId())) {
            throw new IllegalArgumentException("该病害不属于这座桥");
        }
        Integer level = disease.getLevel() > 0 ? disease.getLevel() : null;
        DiseaseCauseAnalysis analysis = entryId.isEmpty()
                ? diseaseCauseMatchService.analyze(disease, level, null)
                : diseaseCauseMatchService.analyze(disease, level, entryId);
        Map<String, Object> data = envelope("disease", disease.getTaskId(), disease.getBuildingId(),
                bridgeName(disease.getBuildingId()), disease.getYear(), 1, 1, 1, false, QUOTE_HINT);
        data.put("results", List.of(toItem(disease, 1, analysis, true)));
        return data;
    }

    private Map<String, Object> matchScope(Long taskId, Long bridgeId, Integer year, Integer minLevel) {
        Long projectId = null;
        Long effectiveBridgeId = bridgeId;
        String scope = bridgeId != null && taskId == null ? "bridge" : "task";
        if (taskId != null) {
            Task task = taskService.selectTaskById(taskId);
            if (task == null) {
                throw new IllegalArgumentException("未找到任务，id=" + taskId);
            }
            if (task.getProjectId() == null || task.getBuildingId() == null) {
                throw new IllegalArgumentException("任务缺少项目或桥梁");
            }
            if (bridgeId != null && !bridgeId.equals(task.getBuildingId())) {
                throw new IllegalArgumentException("任务和桥梁不一致");
            }
            projectId = task.getProjectId();
            effectiveBridgeId = task.getBuildingId();
        }
        if (effectiveBridgeId == null) {
            throw new IllegalArgumentException("需要 bridgeId");
        }

        Disease query = new Disease();
        query.setBuildingId(effectiveBridgeId);
        if (projectId != null) {
            query.setProjectId(projectId);
        }
        if (year != null) {
            query.setYear(year);
        }
        List<Disease> loaded = diseaseMapper.selectDiseaseList(query);
        if (loaded == null) {
            loaded = List.of();
        }
        List<Disease> diseases = new ArrayList<>();
        for (Disease disease : loaded) {
            if (year != null && (disease.getYear() == null || !year.equals(disease.getYear()))) {
                continue;
            }
            if (minLevel != null && disease.getLevel() < minLevel) {
                continue;
            }
            diseases.add(disease);
        }

        List<Group> groups = group(diseases);
        boolean truncated = groups.size() > MAX_GROUPS;
        List<Group> selected = truncated ? groups.subList(0, MAX_GROUPS) : groups;
        StringBuilder message = new StringBuilder(QUOTE_HINT);
        if (taskId == null && year == null) {
            message.append("未指定年份，包含这座桥各年的病害。");
        }
        if (groups.isEmpty()) {
            message.append("没有符合条件的病害。");
        } else {
            message.append("同一构件、同一病害类型只分析标度最高的一条。");
            if (truncated) {
                message.append("本次按标度从高到低返回前 ").append(MAX_GROUPS)
                        .append(" 组，共 ").append(groups.size())
                        .append(" 组。请提高 minLevel，或改用 diseaseId 指定一条，不要把剩余病害逐条循环调完。");
            }
        }

        List<Disease> representatives = new ArrayList<>();
        List<Integer> levels = new ArrayList<>();
        for (Group group : selected) {
            representatives.add(group.disease);
            levels.add(group.disease.getLevel() > 0 ? group.disease.getLevel() : null);
        }
        List<DiseaseCauseAnalysis> analyses = representatives.isEmpty()
                ? List.of()
                : diseaseCauseMatchService.analyzeAll(representatives, levels);

        List<Map<String, Object>> results = new ArrayList<>();
        for (int i = 0; i < selected.size(); i++) {
            DiseaseCauseAnalysis analysis = i < analyses.size()
                    ? analyses.get(i)
                    : DiseaseCauseAnalysis.of(DiseaseCauseMatch.of(DiseaseCauseMatch.FAILED, "匹配结果缺失", 0));
            results.add(toItem(selected.get(i).disease, selected.get(i).instanceCount, analysis, false));
        }

        Map<String, Object> data = envelope(scope, taskId, effectiveBridgeId, bridgeName(effectiveBridgeId), year,
                diseases.size(), groups.size(), results.size(), truncated, message.toString());
        data.put("results", results);
        return data;
    }

    private Map<String, Object> envelope(String scope, Long taskId, Long bridgeId, String bridgeName, Integer year,
                                         int diseaseCount, int groupCount, int returned, boolean truncated,
                                         String message) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("scope", scope);
        if (taskId != null) {
            data.put("taskId", taskId);
        }
        if (bridgeId != null) {
            data.put("bridgeId", bridgeId);
        }
        putText(data, "bridgeName", bridgeName);
        if (year != null) {
            data.put("year", year);
        }
        data.put("diseaseCount", diseaseCount);
        data.put("groupCount", groupCount);
        data.put("returned", returned);
        data.put("truncated", truncated);
        data.put("message", message);
        return data;
    }

    private Map<String, Object> toItem(Disease disease, int instanceCount, DiseaseCauseAnalysis analysis,
                                       boolean includeFullSuggestion) {
        DiseaseCauseMatch match = analysis.getMatch();
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("diseaseId", disease.getId());
        if (disease.getTaskId() != null) {
            item.put("taskId", disease.getTaskId());
        }
        if (disease.getBuildingId() != null) {
            item.put("bridgeId", disease.getBuildingId());
        }
        putText(item, "component", disease.getBiObjectName());
        putText(item, "position", disease.getPosition());
        putText(item, "type", shortType(disease));
        item.put("level", disease.getLevel());
        item.put("instanceCount", instanceCount);
        item.put("status", match.getStatus());
        putText(item, "cause", match.getCause());
        putText(item, "suggestion", match.getSuggestion());
        if (includeFullSuggestion && match.getFullSuggestion() != null
                && !match.getFullSuggestion().equals(match.getSuggestion())) {
            item.put("fullSuggestion", match.getFullSuggestion());
        }
        putText(item, "entryId", match.getEntryId());
        putText(item, "sheet", match.getSheet());
        putText(item, "matchedComponent", match.getComponent());
        putText(item, "defectType", match.getDefectType());
        putText(item, "defectName", match.getDefectName());
        putText(item, "reason", match.getReason());
        item.put("candidateCount", match.getCandidateCount());
        if (analysis.isOutsideRoute()) {
            item.put("outsideRoute", true);
        }
        putText(item, "recordedCause", disease.getCause());
        putText(item, "recordedRepairRecommendation", disease.getRepairRecommendation());
        if (!analysis.getNearbyEntries().isEmpty()) {
            List<Map<String, Object>> nearby = new ArrayList<>();
            for (DiseaseCauseAnalysis.NearbyEntry entry : analysis.getNearbyEntries()) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", entry.getId());
                putText(row, "sheet", entry.getSheet());
                putText(row, "component", entry.getComponent());
                putText(row, "defectType", entry.getDefectType());
                putText(row, "defectName", entry.getDefectName());
                putText(row, "condition", entry.getCondition());
                nearby.add(row);
            }
            item.put("nearbyEntries", nearby);
            if (analysis.isNearbyTruncated()) {
                item.put("nearbyTruncated", true);
            }
        }
        return item;
    }

    private String bridgeName(Long bridgeId) {
        if (bridgeId == null) {
            return null;
        }
        Building building = buildingService.selectBuildingById(bridgeId);
        return building == null ? null : building.getName();
    }

    static List<Group> group(List<Disease> diseases) {
        Map<String, List<Disease>> buckets = new LinkedHashMap<>();
        for (Disease disease : diseases) {
            if (disease == null) {
                continue;
            }
            String key = (disease.getBiObjectId() == null ? "none-" + disease.getId() : disease.getBiObjectId())
                    + "|" + shortType(disease);
            buckets.computeIfAbsent(key, ignored -> new ArrayList<>()).add(disease);
        }
        List<Group> groups = new ArrayList<>();
        for (List<Disease> bucket : buckets.values()) {
            Disease representative = bucket.stream().max(Comparator.comparingInt(Disease::getLevel)
                    .thenComparing(disease -> disease.getId() == null ? 0L : disease.getId())).orElseThrow();
            groups.add(new Group(representative, bucket.size()));
        }
        groups.sort(Comparator.comparingInt((Group group) -> group.disease.getLevel()).reversed()
                .thenComparing(group -> shortType(group.disease))
                .thenComparing(group -> group.disease.getId() == null ? 0L : group.disease.getId()));
        return groups;
    }

    private static String shortType(Disease disease) {
        String type = disease.getType();
        if ((type == null || type.isBlank()) && disease.getDiseaseType() != null) {
            type = disease.getDiseaseType().getName();
        }
        if (type == null) {
            return "";
        }
        return type.substring(type.lastIndexOf('#') + 1).trim();
    }

    private static Long positive(Long id, String name) {
        if (id == null) {
            return null;
        }
        if (id <= 0) {
            throw new IllegalArgumentException(name + " 无效");
        }
        return id;
    }

    private static void putText(Map<String, Object> target, String field, String value) {
        if (value != null && !value.isBlank()) {
            target.put(field, value);
        }
    }

    static final class Group {
        private final Disease disease;
        private final int instanceCount;

        private Group(Disease disease, int instanceCount) {
            this.disease = disease;
            this.instanceCount = instanceCount;
        }
    }
}

package edu.whut.cs.bi.api.disease;

import lombok.Data;

/**
 * MCP 成因匹配请求。diseaseId 分析一条病害；taskId 或 bridgeId 分析该范围。
 * entryId 只与 diseaseId 一起使用，表示改取知识库中指定条目的原文。
 */
@Data
public class DiseaseCauseMatchRequest {

    private Long diseaseId;

    private Long taskId;

    private Long bridgeId;

    /** 只在按桥查询、或需要限定任务所在年份时使用 */
    private Integer year;

    /** 只在任务或桥梁范围生效：标度低于此值的病害不分析 */
    private Integer minLevel;

    /** 知识库条目 id，例如 BEAM-3。必须同时提供 diseaseId */
    private String entryId;
}

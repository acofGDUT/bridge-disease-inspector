package edu.whut.cs.bi.rag.mcp;

import java.util.Map;

/**
 * query_diseases 在项目年份对不上时给模型的说明。年份指 bi_project.year。
 */
final class DiseaseYearMessages {

    static final String NO_DISEASE_RECORDS = "这座桥没有病害记录。";
    static final String BRIDGE_NOT_FOUND = "未找到指定的桥梁";

    private DiseaseYearMessages() {
    }

    static String whenYearMisses(int year, int total, int unknownYear, Map<String, Integer> byYear) {
        if (total <= 0) {
            return NO_DISEASE_RECORDS;
        }
        StringBuilder text = new StringBuilder();
        text.append(year).append(" 年项目下没有病害。这座桥不按年份共 ").append(total).append(" 条");
        if (unknownYear > 0) {
            text.append("，其中项目年份未知 ").append(unknownYear).append(" 条");
        }
        if (byYear != null && !byYear.isEmpty()) {
            text.append("，已有项目年份：");
            boolean first = true;
            for (Map.Entry<String, Integer> entry : byYear.entrySet()) {
                if (!first) {
                    text.append("、");
                }
                first = false;
                text.append(entry.getKey()).append("（").append(entry.getValue()).append(" 条）");
            }
        }
        text.append("。没有出现的年份不要下结论");
        if (unknownYear > 0) {
            text.append("，未知年份的病害不要说成这一年是 0 条");
        }
        text.append("。");
        return text.toString();
    }

    static String whenYearUnknown(int unknownYear, boolean hasKnownYear) {
        if (unknownYear <= 0) {
            return null;
        }
        if (!hasKnownYear) {
            return "这 " + unknownYear + " 条病害都没有项目年份。按年份查询会得到 0 条，不要据此说每一年都是 0。";
        }
        return "另有 " + unknownYear + " 条病害没有项目年份，不要把它们算进任何一年。";
    }
}

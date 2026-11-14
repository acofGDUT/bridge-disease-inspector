package edu.whut.cs.bi.api.evaluation;

import edu.whut.cs.bi.biz.domain.Project;

import java.time.ZoneId;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 部门项目列表的纯判断：项目是否落在给定部门，以及日期展示。
 */
public final class DepartmentProjectList {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    private DepartmentProjectList() {
    }

    public static boolean belongsTo(Project project, Set<Long> deptIds) {
        if (project == null || deptIds == null || deptIds.isEmpty()) {
            return false;
        }
        return deptIds.contains(project.getDeptId()) || deptIds.contains(project.getOwnerDeptId());
    }

    public static boolean nameContains(String deptName, String keyword) {
        if (deptName == null || keyword == null || keyword.isBlank()) {
            return false;
        }
        return deptName.contains(keyword.trim());
    }

    public static Map<String, Object> projectRow(Project project, String deptName, String ownerDeptName) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("projectId", project.getId());
        row.put("projectName", project.getName());
        if (project.getYear() != null) {
            row.put("year", project.getYear());
        }
        if (project.getCode() != null && !project.getCode().isBlank()) {
            row.put("code", project.getCode());
        }
        String start = format(project.getStartDate());
        if (start != null) {
            row.put("startDate", start);
        }
        String end = format(project.getEndDate());
        if (end != null) {
            row.put("endDate", end);
        }
        if (deptName != null && !deptName.isBlank()) {
            row.put("deptName", deptName);
        }
        if (ownerDeptName != null && !ownerDeptName.isBlank()) {
            row.put("ownerDeptName", ownerDeptName);
        }
        return row;
    }

    private static String format(Date date) {
        if (date == null) {
            return null;
        }
        return new Date(date.getTime()).toInstant().atZone(SHANGHAI).toLocalDate().toString();
    }
}

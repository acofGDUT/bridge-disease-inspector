package edu.whut.cs.bi.api.evaluation;

import edu.whut.cs.bi.biz.domain.Project;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DepartmentProjectListTest {

    @Test
    void belongsToEitherUndertakingOrOwnerDepartment() {
        Project project = new Project();
        project.setDeptId(10L);
        project.setOwnerDeptId(20L);

        assertTrue(DepartmentProjectList.belongsTo(project, Set.of(10L)));
        assertTrue(DepartmentProjectList.belongsTo(project, Set.of(20L)));
        assertFalse(DepartmentProjectList.belongsTo(project, Set.of(30L)));
        assertFalse(DepartmentProjectList.belongsTo(project, Set.of()));
    }

    @Test
    void departmentNameMatchesByContainment() {
        assertTrue(DepartmentProjectList.nameContains("检测一室", "检测"));
        assertFalse(DepartmentProjectList.nameContains("检测一室", "研发"));
        assertFalse(DepartmentProjectList.nameContains(null, "检测"));
    }

    @Test
    void projectRowUsesWebDepartmentLabels() {
        Project project = new Project();
        project.setId(7L);
        project.setName("临江高速2026年定期检查");
        project.setYear(2026);
        project.setCode("LJ-2026");

        Map<String, Object> row = DepartmentProjectList.projectRow(project, "检测一室", "桥梁中心");

        assertEquals(7L, row.get("projectId"));
        assertEquals("检测一室", row.get("deptName"));
        assertEquals("桥梁中心", row.get("ownerDeptName"));
        assertEquals(2026, row.get("year"));
    }
}

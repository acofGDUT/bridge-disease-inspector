package edu.whut.cs.bi.rag.mcp;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class DiseaseYearMessagesTest {

    @Test
    void emptyBridgeSaysThereAreNoRecords() {
        assertEquals("这座桥没有病害记录。", DiseaseYearMessages.whenYearMisses(2026, 0, 0, Map.of()));
    }

    @Test
    void missingYearPointsAtKnownProjectYears() {
        Map<String, Integer> byYear = new LinkedHashMap<>();
        byYear.put("2024", 12);
        byYear.put("2025", 3);
        assertEquals(
                "2026 年项目下没有病害。这座桥不按年份共 15 条，已有项目年份：2024（12 条）、2025（3 条）。没有出现的年份不要下结论。",
                DiseaseYearMessages.whenYearMisses(2026, 15, 0, byYear));
    }

    @Test
    void unknownProjectYearIsNotZeroForTheRequestedYear() {
        assertEquals(
                "2026 年项目下没有病害。这座桥不按年份共 40 条，其中项目年份未知 40 条。没有出现的年份不要下结论，未知年份的病害不要说成这一年是 0 条。",
                DiseaseYearMessages.whenYearMisses(2026, 40, 40, Map.of()));
    }

    @Test
    void unfilteredResultNamesRowsWithoutAProjectYear() {
        assertNull(DiseaseYearMessages.whenYearUnknown(0, false));
        assertEquals(
                "这 8 条病害都没有项目年份。按年份查询会得到 0 条，不要据此说每一年都是 0。",
                DiseaseYearMessages.whenYearUnknown(8, false));
        assertEquals(
                "另有 2 条病害没有项目年份，不要把它们算进任何一年。",
                DiseaseYearMessages.whenYearUnknown(2, true));
    }
}

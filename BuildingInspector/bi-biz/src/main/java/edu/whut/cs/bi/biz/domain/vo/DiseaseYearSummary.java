package edu.whut.cs.bi.biz.domain.vo;

import lombok.Data;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 一座桥不按年份筛选时的病害分布。byYear 只包含有项目年份的条数。
 */
@Data
public class DiseaseYearSummary {

    private int total;

    private int unknownYear;

    private Map<Integer, Integer> byYear = new LinkedHashMap<>();
}

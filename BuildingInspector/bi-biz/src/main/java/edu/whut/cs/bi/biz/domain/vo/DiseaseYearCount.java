package edu.whut.cs.bi.biz.domain.vo;

import lombok.Data;

/**
 * 一座桥在某个项目年份下的病害条数。year 为空表示病害没有挂上项目年份。
 */
@Data
public class DiseaseYearCount {

    private Integer year;

    private Long count;
}

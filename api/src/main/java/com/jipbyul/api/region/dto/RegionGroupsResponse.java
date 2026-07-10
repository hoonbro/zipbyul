package com.jipbyul.api.region.dto;

import java.util.List;

/** 시/도 계층 지역 목록(RG1/RG2). 건수는 지역 칩 뱃지용. */
public record RegionGroupsResponse(List<Sido> sidos) {

    public record Sido(String sidoCode, String sidoName, List<Region> regions) {}

    public record Region(
            String bjdCode,
            String guName,
            long announcementCount,
            long transactionCount) {}
}

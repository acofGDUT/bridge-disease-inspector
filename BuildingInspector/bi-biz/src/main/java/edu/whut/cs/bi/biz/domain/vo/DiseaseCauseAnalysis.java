package edu.whut.cs.bi.biz.domain.vo;

import java.util.List;

/**
 * 一次成因匹配的结果。未匹配时 nearbyEntries 只含条目索引，不含成因和处治建议全文。
 */
public class DiseaseCauseAnalysis {

    private final DiseaseCauseMatch match;
    private final List<NearbyEntry> nearbyEntries;
    private final boolean outsideRoute;
    private final boolean nearbyTruncated;

    private DiseaseCauseAnalysis(DiseaseCauseMatch match, List<NearbyEntry> nearbyEntries,
                                 boolean outsideRoute, boolean nearbyTruncated) {
        this.match = match;
        this.nearbyEntries = nearbyEntries == null ? List.of() : List.copyOf(nearbyEntries);
        this.outsideRoute = outsideRoute;
        this.nearbyTruncated = nearbyTruncated;
    }

    public static DiseaseCauseAnalysis of(DiseaseCauseMatch match) {
        return new DiseaseCauseAnalysis(match, List.of(), false, false);
    }

    public static DiseaseCauseAnalysis of(DiseaseCauseMatch match, List<NearbyEntry> nearbyEntries,
                                          boolean outsideRoute, boolean nearbyTruncated) {
        return new DiseaseCauseAnalysis(match, nearbyEntries, outsideRoute, nearbyTruncated);
    }

    public DiseaseCauseMatch getMatch() {
        return match;
    }

    public List<NearbyEntry> getNearbyEntries() {
        return nearbyEntries;
    }

    public boolean isOutsideRoute() {
        return outsideRoute;
    }

    public boolean isNearbyTruncated() {
        return nearbyTruncated;
    }

    public static class NearbyEntry {
        private final String id;
        private final String sheet;
        private final String component;
        private final String defectType;
        private final String defectName;
        private final String condition;

        public NearbyEntry(String id, String sheet, String component, String defectType,
                           String defectName, String condition) {
            this.id = id;
            this.sheet = sheet;
            this.component = component;
            this.defectType = defectType;
            this.defectName = defectName;
            this.condition = condition;
        }

        public String getId() {
            return id;
        }

        public String getSheet() {
            return sheet;
        }

        public String getComponent() {
            return component;
        }

        public String getDefectType() {
            return defectType;
        }

        public String getDefectName() {
            return defectName;
        }

        public String getCondition() {
            return condition;
        }
    }
}

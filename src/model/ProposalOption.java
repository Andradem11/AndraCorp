package model;

public record ProposalOption(
        String optionId,
        String title,
        String description,
        double materialCostChange,
        double laborCostChange,
        double otherCostChange,
        int scheduleImpactDays
) {
    public double getTotalCostImpact() {
        return materialCostChange
                + laborCostChange
                + otherCostChange;
    }
}
import { Text } from "@mantine/core";
import { percent } from "@/common/utils";
import type { ApprovalRecommendation as Recommendation } from "@/rpc/types";
import { OUTCOME_LABEL } from "./sessionDisplay";

/// The agent's suggested outcome for an approval — the outcome, its confidence and rationale when given.
export function ApprovalRecommendation(p: { recommendation: Recommendation }) {
  const { recommendation } = p;
  return (
    <Text size="sm">
      Agent recommends <b>{OUTCOME_LABEL[recommendation.outcome.type]}</b>
      {recommendation.confidence != null ? ` with ${percent.format(recommendation.confidence)} confidence` : ""}.
      {recommendation.rationale ? ` Rationale: ${recommendation.rationale}` : ""}
    </Text>
  );
}

/// The recommendation in a few words, beside its folded label — "Reject · 95%".
export function recommendationSummary(recommendation: Recommendation): string {
  const outcome = OUTCOME_LABEL[recommendation.outcome.type];
  return recommendation.confidence == null ? outcome : `${outcome} · ${percent.format(recommendation.confidence)}`;
}

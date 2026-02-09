package oop.domain.pruning;

import oop.domain.model.UtilityProbabilityList;

import static oop.infrastructure.util.NumericalConstants.EPSILON;

/**
 * Tier-2 pruning strategy based on the Positive Transaction-Weighted Utility (PTWU) bound.
 *
 * <p>PTWU provides a monotone upper bound on the Expected Utility of any superset:
 * <pre>
 *   PTWU(X ∪ {j}) = min(PTWU(X), PTWU({j}))
 *   EU(X) ≤ PTWU(X)
 * </pre>
 *
 * <p><b>Monotone property:</b> For any superset {@code Y ⊇ X},
 * {@code PTWU(Y) ≤ PTWU(X)}, because the joined list can only shrink the
 * transaction intersection.  Therefore if {@code PTWU(X) < threshold},
 * no extension of {@code X} can have {@code EU ≥ threshold}, and the
 * subtree is pruned.
 *
 * <p>This tier operates on the pre-computed {@link oop.domain.model.UtilityProbabilityList#ptwu}
 * field via direct field access (no method call overhead) to minimise cost
 * in the hot extension loop.
 *
 * @see CompositePruningStrategy
 * @see ExistentialProbabilityPruner
 * @see PositiveUpperBoundPruner
 */
public final class PTWUPruner implements PruningStrategy {

    /**
     * Returns {@code true} if the candidate's PTWU falls below the current
     * admission threshold, indicating no extension can be a top-k pattern.
     *
     * <p>Uses direct field access {@code candidate.ptwu} (not a getter) for
     * performance in the hot loop.
     *
     * @param candidate       UPU-List of the candidate pattern
     * @param currentThreshold dynamic minimum EU required for Top-K admission
     * @return {@code true} if the subtree should be pruned
     */
    @Override
    public boolean shouldPrune(UtilityProbabilityList candidate, double currentThreshold) {
        // Direct field access for performance (hot loop)
        return candidate.ptwu < currentThreshold - EPSILON;
    }

    /** {@inheritDoc} */
    @Override
    public String getStrategyName() {
        return "PTWU-Pruner";
    }
}

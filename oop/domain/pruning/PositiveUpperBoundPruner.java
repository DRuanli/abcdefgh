package oop.domain.pruning;

import oop.domain.model.UtilityProbabilityList;

import static oop.infrastructure.util.NumericalConstants.EPSILON;

/**
 * Tier-3 pruning strategy based on the Positive Upper Bound (PUB).
 *
 * <p>PUB is the tightest transaction-based utility bound available during the join:
 * <pre>
 *   PUB(X) = Σ_{T ∋ X} P(X, T) × (u(X, T) + ru(X, T))
 * </pre>
 * where {@code ru(X, T)} is the remaining utility — the sum of positive-profit
 * items ranked after the last item in {@code X} within transaction {@code T}.
 * Because {@code ru} accounts only for items that will appear in future joins,
 * PUB is tighter than PTWU but is more expensive to compute (requires the full
 * UPU-List, not just the pre-cached PTWU scalar).
 *
 * <p><b>Monotone property:</b> For any superset {@code Y ⊇ X},
 * {@code PUB(Y) ≤ PUB(X)}, since extensions can only reduce the remaining
 * suffix and narrow the transaction set.  Hence pruning on PUB is safe and
 * strictly subsumes PTWU pruning.
 *
 * <p>Applied third (after EP and PTWU) because it accesses a pre-computed
 * aggregate field but involves more boundary logic than the raw PTWU scalar.
 *
 * @see CompositePruningStrategy
 * @see PTWUPruner
 */
public final class PositiveUpperBoundPruner implements PruningStrategy {

    /**
     * Returns {@code true} if the candidate's PUB falls below the current
     * admission threshold, guaranteeing no extension can enter the Top-K.
     *
     * @param candidate       UPU-List of the candidate pattern
     * @param currentThreshold dynamic minimum EU required for Top-K admission
     * @return {@code true} if the subtree should be pruned
     */
    @Override
    public boolean shouldPrune(UtilityProbabilityList candidate, double currentThreshold) {
        return candidate.getPositiveUpperBound() < currentThreshold - EPSILON;
    }

    /** {@inheritDoc} */
    @Override
    public String getStrategyName() {
        return "PositiveUB-Pruner";
    }
}

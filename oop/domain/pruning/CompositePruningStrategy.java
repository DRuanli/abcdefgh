package oop.domain.pruning;

import oop.domain.model.UtilityProbabilityList;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Composite pruning strategy that chains multiple {@link PruningStrategy} tiers
 * using short-circuit evaluation.
 *
 * <p>Each call to {@link #shouldPrune} iterates through the registered strategies
 * in order and returns {@code true} on the <em>first</em> match.  This means:
 * <ul>
 *   <li>The cheapest strategy should be listed first (EP, single field).</li>
 *   <li>The most expensive strategy is only reached when cheaper tiers pass.</li>
 * </ul>
 *
 * <p>The canonical three-tier ordering (EP → PTWU → PUB) is constructed by
 * {@link #createThreeTierStrategy(double)}.  Custom orderings are possible via
 * the constructor for experimentation.
 *
 * <h3>Short-circuit correctness</h3>
 * Each tier is independently monotone or antimonotone, so pruning on any single
 * tier is always safe regardless of which other tiers are also active.
 *
 * @see ExistentialProbabilityPruner
 * @see PTWUPruner
 * @see PositiveUpperBoundPruner
 */
public final class CompositePruningStrategy implements PruningStrategy {

    /**
     * Ordered list of pruning tiers; evaluated left-to-right with short-circuit.
     */
    private final List<PruningStrategy> strategies;

    /**
     * Constructs a composite strategy from the given ordered list of tiers.
     *
     * @param strategies pruning strategies applied in order; copied defensively
     */
    public CompositePruningStrategy(List<PruningStrategy> strategies) {
        this.strategies = new ArrayList<>(strategies);
    }

    /**
     * Factory method for the standard three-tier strategy used throughout the algorithm:
     * <ol>
     *   <li>{@link ExistentialProbabilityPruner} — antimonotone, cheapest (single field).</li>
     *   <li>{@link PTWUPruner} — monotone, single scalar comparison.</li>
     *   <li>{@link PositiveUpperBoundPruner} — tightest, pre-computed aggregate.</li>
     * </ol>
     *
     * @param minProbability minimum existential probability threshold
     * @return composite strategy with EP → PTWU → PUB ordering
     */
    public static CompositePruningStrategy createThreeTierStrategy(double minProbability) {
        return new CompositePruningStrategy(Arrays.asList(
            new ExistentialProbabilityPruner(minProbability),
            new PTWUPruner(),
            new PositiveUpperBoundPruner()
        ));
    }

    /**
     * Returns {@code true} if any tier recommends pruning the candidate's subtree.
     * Evaluation stops at the first matching tier (short-circuit).
     *
     * @param candidate       UPU-List of the candidate pattern
     * @param currentThreshold dynamic minimum EU required for Top-K admission
     * @return {@code true} if the subtree should be pruned
     */
    @Override
    public boolean shouldPrune(UtilityProbabilityList candidate, double currentThreshold) {
        for (PruningStrategy strategy : strategies) {
            if (strategy.shouldPrune(candidate, currentThreshold)) {
                return true;  // Short-circuit
            }
        }
        return false;
    }

    /** {@inheritDoc} */
    @Override
    public String getStrategyName() {
        return "Composite(" +
            strategies.stream()
                .map(PruningStrategy::getStrategyName)
                .collect(Collectors.joining(", ")) +
            ")";
    }
}

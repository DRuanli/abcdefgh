package oop.infrastructure.parallel;

import oop.domain.engine.SearchEngine;
import oop.domain.model.ItemRanking;
import oop.domain.model.UtilityProbabilityList;

import java.util.*;
import java.util.concurrent.RecursiveAction;

import static oop.infrastructure.util.NumericalConstants.*;

/**
 * {@link RecursiveAction} that implements ForkJoin prefix-based pattern mining.
 *
 * <p>The full item range {@code [0, n)} is recursively bisected until each leaf
 * task handles a single prefix item.  Work balancing uses PTWU-weighted splitting
 * ({@link WorkBalancedSplitter}) so that high-utility prefixes (which have more
 * transaction-intersection work) are isolated into their own subtasks.
 *
 * <h3>Decomposition strategy</h3>
 * <ol>
 *   <li>If the range has only one item, execute {@link #mineFromPrefix(int)} directly.</li>
 *   <li>If the range size {@code ≤ fineGrainThreshold}, split into one task per item
 *       to maximise work-stealing granularity.</li>
 *   <li>Otherwise, use PTWU-weighted binary split and recurse.</li>
 * </ol>
 *
 * <h3>Prefix pruning</h3>
 * Before invoking the search engine on a prefix, its PTWU is checked against the
 * <em>initial</em> threshold (from {@link TwoThresholdCoordinator}) to avoid
 * starting work on subtrees that cannot contribute to the top-k result.
 *
 * <p>The {@code globalCutoff} pre-computed index ensures only items ranked above
 * the initial threshold are used as extensions (O(1) vs O(log n) binary search
 * per prefix).
 */
public final class PrefixMiningTask extends RecursiveAction {

    private static final long serialVersionUID = 1L;

    private final SearchEngine engine;
    private final ItemRanking itemRanking;
    private final Map<Integer, UtilityProbabilityList> singleItemLists;
    private final TwoThresholdCoordinator thresholdCoordinator;
    /** Inclusive start of the item-index range this task is responsible for. */
    private final int rangeStart;
    /** Exclusive end of the item-index range this task is responsible for. */
    private final int rangeEnd;
    /** Pre-computed first item index whose PTWU exceeds the initial threshold. */
    private final int globalCutoff;
    private final int fineGrainThreshold;
    private final boolean ptwuPruningEnabled;

    /**
     * Constructs a root or child {@code PrefixMiningTask} for the given item range.
     *
     * @param engine               search engine executing the prefix-growth exploration
     * @param itemRanking          total item order (PTWU ascending)
     * @param singleItemLists      UPU-Lists for single-item prefixes
     * @param thresholdCoordinator two-threshold state shared across all tasks
     * @param rangeStart           inclusive start index in {@code itemRanking.getSortedItems()}
     * @param rangeEnd             exclusive end index
     * @param globalCutoff         first item index whose PTWU exceeds the initial threshold
     * @param fineGrainThreshold   range size at which per-item task decomposition begins
     * @param ptwuPruningEnabled   whether to apply PTWU prefix pruning before mining
     */
    public PrefixMiningTask(SearchEngine engine,
                           ItemRanking itemRanking,
                           Map<Integer, UtilityProbabilityList> singleItemLists,
                           TwoThresholdCoordinator thresholdCoordinator,
                           int rangeStart, int rangeEnd,
                           int globalCutoff,
                           int fineGrainThreshold,
                           boolean ptwuPruningEnabled) {
        this.engine = engine;
        this.itemRanking = itemRanking;
        this.singleItemLists = singleItemLists;
        this.thresholdCoordinator = thresholdCoordinator;
        this.rangeStart = rangeStart;
        this.rangeEnd = rangeEnd;
        this.globalCutoff = globalCutoff;
        this.fineGrainThreshold = fineGrainThreshold;
        this.ptwuPruningEnabled = ptwuPruningEnabled;
    }

    @Override
    protected void compute() {
        int rangeSize = rangeEnd - rangeStart;

        if (rangeSize <= 1) {
            // Base case: mine single prefix
            if (rangeStart < itemRanking.getSortedItems().size()) {
                mineFromPrefix(rangeStart);
            }
            return;
        }

        if (rangeSize <= fineGrainThreshold) {
            // Fine-grain decomposition for work-stealing
            List<PrefixMiningTask> subtasks = new ArrayList<>(rangeSize);
            for (int i = rangeStart; i < rangeEnd; i++) {
                subtasks.add(createSubtask(i, i + 1));
            }
            invokeAll(subtasks);
        } else {
            // PTWU-weighted splitting
            int splitPoint = WorkBalancedSplitter.findSplit(
                itemRanking, singleItemLists, rangeStart, rangeEnd);

            invokeAll(
                createSubtask(rangeStart, splitPoint),
                createSubtask(splitPoint, rangeEnd)
            );
        }
    }

    private void mineFromPrefix(int prefixIndex) {
        List<Integer> sortedItems = itemRanking.getSortedItems();
        int prefixItem = sortedItems.get(prefixIndex);
        UtilityProbabilityList prefixList = singleItemLists.get(prefixItem);

        if (prefixList == null || prefixList.entryCount == 0) return;

        if (ptwuPruningEnabled && thresholdCoordinator.shouldPrunePrefix(prefixList.ptwu)) {
            return;
        }

        // Use pre-computed global cutoff (O(1) instead of O(log n) binary search)
        int startIndex = Math.max(prefixIndex + 1, globalCutoff);

        if (startIndex < sortedItems.size()) {
            engine.exploreExtensions(prefixList, startIndex);
        }
    }

    private PrefixMiningTask createSubtask(int start, int end) {
        return new PrefixMiningTask(engine, itemRanking, singleItemLists,
                                   thresholdCoordinator, start, end, globalCutoff,
                                   fineGrainThreshold, ptwuPruningEnabled);
    }
}

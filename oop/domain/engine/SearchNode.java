package oop.domain.engine;

import oop.domain.model.UtilityProbabilityList;

/**
 * Lightweight container for a pending search frontier node.
 *
 * <p>Used by non-recursive search engines ({@link BestFirstSearchEngine},
 * {@link WorstFirstSearchEngine}, {@link BreadthFirstSearchEngine},
 * {@link BeamSearchEngine}) to represent a node in their respective
 * frontier data structure (priority queue, deque, or list).
 *
 * <p>A {@code SearchNode} encodes:
 * <ul>
 *   <li>{@code list} — the UPU-List of the itemset at this node.</li>
 *   <li>{@code startIndex} — the next index into the PTWU-sorted item list
 *       to consider as an extension.  This preserves the canonical prefix-growth
 *       constraint: when node {@code (X, s)} is expanded, only items with
 *       rank ≥ {@code s} are appended, preventing duplicate pattern generation.</li>
 * </ul>
 *
 * <p>Package-private to keep it within the engine subsystem.
 */
final class SearchNode {

    /** UPU-List of the itemset at this search node. */
    final UtilityProbabilityList list;

    /** Next item index (0-based rank) to consider as extension. */
    final int startIndex;

    /**
     * Constructs a search node.
     *
     * @param list       UPU-List of the current itemset
     * @param startIndex first eligible extension index in the sorted item list
     */
    SearchNode(UtilityProbabilityList list, int startIndex) {
        this.list = list;
        this.startIndex = startIndex;
    }
}

package oop.application;

import oop.domain.collection.TopKPatternCollector;
import oop.domain.engine.PatternCollector;
import oop.domain.model.*;
import oop.infrastructure.parallel.TwoThresholdCoordinator;

import java.util.*;

/**
 * Mutable state container that threads data through the three mining phases.
 *
 * <p>Each phase reads from earlier fields and writes to its own output fields.
 * The access pattern is strictly sequential per phase (phases 1–2 are single-threaded
 * or barrier-synchronized before the next phase starts), so no locking is needed on
 * the context fields themselves.  Phase 3 access to the {@link TopKPatternCollector}
 * is thread-safe through the collector's own lock.
 *
 * <h3>Data flow</h3>
 * <pre>
 *   Phase 1 (PREPROCESSING) → itemPTWU, itemExistentialProbabilities, validItems,
 *                             itemRanking, singleItemLists
 *   Phase 2 (INITIALIZATION) → collector (via tryCollect for 1-itemsets),
 *                              thresholdCoordinator.captureInitialThreshold()
 *   Phase 3 (MINING) → collector (via tryCollect for multi-itemsets, parallel)
 * </pre>
 */
public final class MiningContext {

    private final MiningConfiguration config;
    private final ProfitTable profitTable;
    private final List<Transaction> database;

    // Phase 1 outputs
    private Map<Integer, Double> itemPTWU;
    private Map<Integer, Double> itemExistentialProbabilities;
    private Set<Integer> validItems;

    // Phase 2 outputs
    private ItemRanking itemRanking;
    private Map<Integer, UtilityProbabilityList> singleItemLists;

    // Phase 3-5: Pattern collection
    private final TopKPatternCollector collector;  // Concrete type for direct field access
    private final TwoThresholdCoordinator thresholdCoordinator;

    public MiningContext(MiningConfiguration config, ProfitTable profitTable,
                        List<Transaction> database) {
        this.config = config;
        this.profitTable = profitTable;
        this.database = database;
        this.collector = new TopKPatternCollector(config.getK());
        this.thresholdCoordinator = new TwoThresholdCoordinator(collector);
    }

    // Getters and setters
    public MiningConfiguration getConfig() { return config; }
    public ProfitTable getProfitTable() { return profitTable; }
    public List<Transaction> getDatabase() { return database; }

    public Map<Integer, Double> getItemPTWU() { return itemPTWU; }
    public void setItemPTWU(Map<Integer, Double> ptwu) { this.itemPTWU = ptwu; }

    public Map<Integer, Double> getItemExistentialProbabilities() {
        return itemExistentialProbabilities;
    }
    public void setItemExistentialProbabilities(Map<Integer, Double> eps) {
        this.itemExistentialProbabilities = eps;
    }

    public Set<Integer> getValidItems() { return validItems; }
    public void setValidItems(Set<Integer> items) { this.validItems = items; }

    public ItemRanking getItemRanking() { return itemRanking; }
    public void setItemRanking(ItemRanking ranking) { this.itemRanking = ranking; }

    public Map<Integer, UtilityProbabilityList> getSingleItemLists() {
        return singleItemLists;
    }
    public void setSingleItemLists(Map<Integer, UtilityProbabilityList> lists) {
        this.singleItemLists = lists;
    }

    public TopKPatternCollector getCollector() { return collector; }  // Return concrete type
    public TwoThresholdCoordinator getThresholdCoordinator() {
        return thresholdCoordinator;
    }
}

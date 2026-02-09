package oop.cli;

import oop.application.MiningConfiguration;
import oop.infrastructure.util.ValidationUtils;

/**
 * Parses and validates all command-line arguments for the PTK-HUIM miner.
 *
 * <h3>Syntax</h3>
 * <pre>
 *   &lt;database_file&gt; &lt;profit_file&gt; &lt;k&gt; &lt;minProb&gt;
 *       [--debug] [--verbose]
 *       [--parallelism N]
 *       [--strategy DFS|SORTED_DFS|TWO_PHASE_DFS|BEST_FIRST|WORST_FIRST|BREADTH_FIRST|BEAM|IDDFS|RANDOM_DFS]
 *       [--beam-width N]
 *       [--scope SEQUENTIAL|PARALLEL_PREP|PARALLEL_MINING|FULL_PARALLEL]
 *       [--fine-grain N]
 *       [--no-ep-pruning]
 *       [--no-ptwu-pruning]
 *       [--threshold-log &lt;path&gt;]
 * </pre>
 *
 * <p>After {@link #parse(String[])} succeeds, call {@link #buildConfiguration()} to
 * obtain an immutable {@link MiningConfiguration} ready for {@link oop.application.MiningOrchestrator}.
 */
public final class ArgumentParser {

    private String databaseFile;
    private String profitFile;
    private int k;
    private double minProbability;
    private boolean debugMode = false;
    private boolean verboseMode = false;
    private int parallelism = Runtime.getRuntime().availableProcessors();
    private MiningConfiguration.SearchStrategy searchStrategy = MiningConfiguration.SearchStrategy.DFS;
    private int beamWidth = 100;
    private MiningConfiguration.ParallelizationScope parallelizationScope =
        MiningConfiguration.ParallelizationScope.FULL_PARALLEL;
    private int fineGrainThreshold = 16;
    private boolean epPruningEnabled = true;
    private boolean ptwuPruningEnabled = true;
    private String thresholdLogPath = null;

    /**
     * Parses command-line arguments.
     *
     * @param args Command-line arguments
     * @throws IllegalArgumentException if arguments are invalid
     */
    public void parse(String[] args) {
        if (args.length < 4) {
            throw new IllegalArgumentException(
                "Usage: java ... <database_file> <profit_file> <k> <minProb> [--debug] [--verbose] [--parallelism N]");
        }

        // Required arguments
        databaseFile = args[0];
        profitFile = args[1];

        try {
            k = Integer.parseInt(args[2]);
            ValidationUtils.validatePositive(k, "k");
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("k must be a positive integer");
        }

        try {
            minProbability = Double.parseDouble(args[3]);
            ValidationUtils.validateProbability(minProbability, "minProbability");
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("minProbability must be a number in [0, 1]");
        }

        // Optional flags
        for (int i = 4; i < args.length; i++) {
            String arg = args[i];

            if ("--debug".equals(arg)) {
                debugMode = true;
            } else if ("--verbose".equals(arg)) {
                verboseMode = true;
                debugMode = true; // verbose implies debug
            } else if ("--parallelism".equals(arg)) {
                if (i + 1 >= args.length) {
                    throw new IllegalArgumentException("--parallelism requires a value");
                }
                try {
                    parallelism = Integer.parseInt(args[++i]);
                    ValidationUtils.validatePositive(parallelism, "parallelism");
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("parallelism must be a positive integer");
                }
            } else if ("--strategy".equals(arg)) {
                if (i + 1 >= args.length) {
                    throw new IllegalArgumentException("--strategy requires a value");
                }
                String stratStr = args[++i].toUpperCase();
                try {
                    searchStrategy = MiningConfiguration.SearchStrategy.valueOf(stratStr);
                } catch (IllegalArgumentException e) {
                    throw new IllegalArgumentException(
                        "Unknown strategy: " + stratStr +
                        ". Valid: DFS, BEST_FIRST, BREADTH_FIRST, BEAM, IDDFS");
                }
            } else if ("--beam-width".equals(arg)) {
                if (i + 1 >= args.length) {
                    throw new IllegalArgumentException("--beam-width requires a value");
                }
                try {
                    beamWidth = Integer.parseInt(args[++i]);
                    ValidationUtils.validatePositive(beamWidth, "beamWidth");
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("beam-width must be a positive integer");
                }
            } else if ("--scope".equals(arg)) {
                if (i + 1 >= args.length) {
                    throw new IllegalArgumentException("--scope requires a value");
                }
                String scopeStr = args[++i].toUpperCase();
                try {
                    parallelizationScope = MiningConfiguration.ParallelizationScope.valueOf(scopeStr);
                } catch (IllegalArgumentException e) {
                    throw new IllegalArgumentException(
                        "Unknown scope: " + scopeStr +
                        ". Valid: SEQUENTIAL, PARALLEL_PREP, PARALLEL_MINING, FULL_PARALLEL");
                }
            } else if ("--fine-grain".equals(arg)) {
                if (i + 1 >= args.length) {
                    throw new IllegalArgumentException("--fine-grain requires a value");
                }
                try {
                    fineGrainThreshold = Integer.parseInt(args[++i]);
                    ValidationUtils.validatePositive(fineGrainThreshold, "fineGrainThreshold");
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("fine-grain must be a positive integer");
                }
            } else if ("--no-ep-pruning".equals(arg)) {
                epPruningEnabled = false;
            } else if ("--no-ptwu-pruning".equals(arg)) {
                ptwuPruningEnabled = false;
            } else if ("--threshold-log".equals(arg)) {
                if (i + 1 >= args.length) {
                    throw new IllegalArgumentException("--threshold-log requires a file path");
                }
                thresholdLogPath = args[++i];
            } else {
                throw new IllegalArgumentException("Unknown argument: " + arg);
            }
        }
    }

    /**
     * Creates a MiningConfiguration from parsed arguments.
     *
     * @return Mining configuration
     */
    public MiningConfiguration buildConfiguration() {
        return new MiningConfiguration.Builder()
            .setK(k)
            .setMinProbability(minProbability)
            .setParallelism(parallelism)
            .setDebugMode(debugMode)
            .setVerboseMode(verboseMode)
            .setSearchStrategy(searchStrategy)
            .setBeamWidth(beamWidth)
            .setParallelizationScope(parallelizationScope)
            .setFineGrainThreshold(fineGrainThreshold)
            .setEpPruningEnabled(epPruningEnabled)
            .setPtwuPruningEnabled(ptwuPruningEnabled)
            .setThresholdLogPath(thresholdLogPath)
            .build();
    }

    public String getDatabaseFile() { return databaseFile; }
    public String getProfitFile() { return profitFile; }
    public int getK() { return k; }
    public double getMinProbability() { return minProbability; }
    public boolean isDebugMode() { return debugMode; }
    public boolean isVerboseMode() { return verboseMode; }
    public int getParallelism() { return parallelism; }
    public MiningConfiguration.SearchStrategy getSearchStrategy() { return searchStrategy; }
    public int getBeamWidth() { return beamWidth; }
    public MiningConfiguration.ParallelizationScope getParallelizationScope() { return parallelizationScope; }
    public int getFineGrainThreshold() { return fineGrainThreshold; }
}

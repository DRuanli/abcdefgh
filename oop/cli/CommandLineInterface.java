package oop.cli;

import oop.application.MiningConfiguration;
import oop.application.MiningOrchestrator;
import oop.domain.model.HighUtilityPattern;
import oop.domain.model.ProfitTable;
import oop.domain.model.Transaction;
import oop.infrastructure.io.FileProfitTableReader;
import oop.infrastructure.io.FileTransactionReader;

import java.io.IOException;
import java.util.List;

/**
 * Command-line entry point for the PTK-HUIM miner.
 *
 * <h3>Usage</h3>
 * <pre>
 *   java oop.cli.CommandLineInterface &lt;database&gt; &lt;profits&gt; &lt;k&gt; &lt;minProb&gt; [options]
 * </pre>
 *
 * <p>Required positional arguments:
 * <ol>
 *   <li>{@code database} — path to the transaction database file</li>
 *   <li>{@code profits}  — path to the profit table file</li>
 *   <li>{@code k}        — number of top patterns to return (positive integer)</li>
 *   <li>{@code minProb}  — minimum existential probability threshold ({@code ∈ [0, 1]})</li>
 * </ol>
 *
 * <p>Optional flags are parsed by {@link ArgumentParser}.  Results are printed
 * to stdout; phase-level debug output goes to stderr.  Exit code is non-zero
 * on any error.
 *
 * @see ArgumentParser
 * @see MiningOrchestrator
 */
public final class CommandLineInterface {



    public static void main(String[] args) {
        try {
            // Parse arguments
            ArgumentParser parser = new ArgumentParser();
            parser.parse(args);

            // Build configuration
            MiningConfiguration config = parser.buildConfiguration();

            if (config.isDebugMode()) {
                System.err.println("[CLI] Starting PTK-HUIM mining...");
                System.err.printf("[CLI] Parameters: k=%d, minProb=%.4f, parallelism=%d%n",
                    parser.getK(), parser.getMinProbability(), parser.getParallelism());
            }

            // Load data
            if (config.isDebugMode()) {
                System.err.printf("[CLI] Loading database from: %s%n", parser.getDatabaseFile());
            }
            List<Transaction> database = loadDatabase(parser.getDatabaseFile());

            if (config.isDebugMode()) {
                System.err.printf("[CLI] Loading profit table from: %s%n", parser.getProfitFile());
            }
            ProfitTable profitTable = loadProfitTable(parser.getProfitFile());

            if (config.isDebugMode()) {
                System.err.printf("[CLI] Database size: %d transactions%n", database.size());
                System.err.printf("[CLI] Profit table size: %d items%n", profitTable.size());
            }

            // Execute mining
            long startTime = System.currentTimeMillis();

            MiningOrchestrator orchestrator = new MiningOrchestrator(config, profitTable);
            List<HighUtilityPattern> patterns = orchestrator.mine(profitTable, database);

            long endTime = System.currentTimeMillis();
            long endMemory = getUsedMemory();

            // Display results — report total heap in use (always non-negative, comparable to SPMF)
            double memoryUsedMB = endMemory / (1024.0 * 1024.0);
            ResultFormatter formatter = new ResultFormatter(config.isVerboseMode());
            formatter.printResults(patterns, endTime - startTime, memoryUsedMB);

        } catch (IllegalArgumentException e) {
            System.err.println("Error: " + e.getMessage());
            System.exit(1);
        } catch (IOException e) {
            System.err.println("I/O Error: " + e.getMessage());
            e.printStackTrace();
            System.exit(1);
        } catch (Exception e) {
            System.err.println("Unexpected error: " + e.getMessage());
            e.printStackTrace();
            System.exit(1);
        }
    }

    private static List<Transaction> loadDatabase(String filePath) throws IOException {
        FileTransactionReader reader = new FileTransactionReader();
        return reader.readTransactions(filePath);
    }

    private static ProfitTable loadProfitTable(String filePath) throws IOException {
        FileProfitTableReader reader = new FileProfitTableReader();
        return reader.readProfitTable(filePath);
    }

    private static long getUsedMemory() {
        Runtime runtime = Runtime.getRuntime();
        return runtime.totalMemory() - runtime.freeMemory();
    }
}

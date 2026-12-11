package imsfu;

// Counters reported for each run or batch.
public final class Stats {
    public long tStart;
    public double partitionSec;
    public double miningSec;
    public double totalSec;
    public long candidates;
    public long expansions;
    public long partitionsTotal;
    public long partitionsMined;
    public long partitionsSkippedUntouched;
    public long partitionsSkippedPtwu;
    public long itemsPrunedHeader;
    public long reEvaluated;
    public long bytesRead;
    public long bytesWritten;
    public long peakMemBytes;
    public int patterns;
    public boolean compacted;

    private final Runtime rt = Runtime.getRuntime();

    public void start() {
        tStart = System.nanoTime();
        sampleMem();
    }

    public void sampleMem() {
        long used = rt.totalMemory() - rt.freeMemory();
        if (used > peakMemBytes) {
            peakMemBytes = used;
        }
    }

    public void finish() {
        sampleMem();
        totalSec = (System.nanoTime() - tStart) / 1e9;
        miningSec = totalSec - partitionSec;
    }

    public double peakMemMB() {
        return peakMemBytes / 1024.0 / 1024.0;
    }

    public String header() {
        return "runtime_s\tpartition_s\tmining_s\tpeak_MB\tcandidates\texpansions\tpatterns"
                + "\tpart_total\tpart_mined\tpart_skip_untouched\tpart_skip_ptwu\titems_pruned_header"
                + "\treevaluated\tMB_read\tMB_written\tcompacted";
    }

    public String row() {
        return String.format(java.util.Locale.ROOT,
                "%.3f\t%.3f\t%.3f\t%.1f\t%d\t%d\t%d\t%d\t%d\t%d\t%d\t%d\t%d\t%.2f\t%.2f\t%s",
                totalSec, partitionSec, miningSec, peakMemMB(), candidates, expansions, patterns,
                partitionsTotal, partitionsMined, partitionsSkippedUntouched, partitionsSkippedPtwu,
                itemsPrunedHeader, reEvaluated, bytesRead / 1e6, bytesWritten / 1e6, compacted ? "yes" : "no");
    }
}

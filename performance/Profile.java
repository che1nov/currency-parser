import java.nio.file.Path;
import java.util.*;
import jdk.jfr.consumer.*;

/** Keep only aggregate CPU data and Java method names from the measured JTL window. */
class Profile {
    public static void main(String[] args) throws Exception {
        long start = Long.parseLong(args[1]), end = Long.parseLong(args[2]);
        var cpu = new DoubleSummaryStatistics();
        var stacks = new HashMap<String, Integer>();
        int samples = 0;
        try (var file = new RecordingFile(Path.of(args[0]))) {
            while (file.hasMoreEvents()) {
                var e = file.readEvent();
                long ms = e.getStartTime().toEpochMilli();
                if (ms < start || ms > end) continue;
                if (e.getEventType().getName().equals("jdk.CPULoad")) {
                    cpu.accept(e.getFloat("jvmUser") + e.getFloat("jvmSystem"));
                }
                if (!e.getEventType().getName().equals("jdk.ExecutionSample") || e.getStackTrace() == null) continue;
                samples++;
                var seen = new HashSet<String>();
                for (var frame : e.getStackTrace().getFrames()) {
                    var method = frame.getMethod();
                    String name = method.getType().getName() + "." + method.getName();
                    if (name.startsWith("ru.study.rates.") && seen.add(name)) stacks.merge(name, 1, Integer::sum);
                }
            }
        }
        System.out.println("JVM CPU fraction " + cpu);
        System.out.println("Execution samples " + samples);
        stacks.entrySet().stream().sorted(Map.Entry.<String,Integer>comparingByValue().reversed())
                .limit(25).forEach(item -> System.out.println(item.getKey() + " " + item.getValue()));
    }
}

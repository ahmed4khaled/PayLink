import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import jdk.jfr.consumer.RecordingFile;

/** Summarize only samples inside the measured UTC interval. Do not export raw recordings. */
class ProfileWindow {
    public static void main(String[] args) throws Exception {
        double start = Double.parseDouble(args[1]);
        double end = start + Double.parseDouble(args[2]);
        var methods = new HashMap<String, Integer>();
        int parks = 0;
        int pool = 0;
        int n = 0;
        try (var file = new RecordingFile(Path.of(args[0]))) {
            while (file.hasMoreEvents()) {
                var event = file.readEvent();
                var ts = event.getStartTime().toEpochMilli() / 1000d;
                if (ts < start || ts >= end) continue;
                var type = event.getEventType().getName();
                var stack = event.getStackTrace();
                if (stack == null || stack.getFrames().isEmpty()) continue;
                if ("jdk.ExecutionSample".equals(type)) {
                    n++;
                    var method = stack.getFrames().getFirst().getMethod();
                    methods.merge(method.getType().getName() + "." + method.getName(), 1, Integer::sum);
                } else if ("jdk.ThreadPark".equals(type)) {
                    parks++;
                    if (stack.getFrames().stream().anyMatch(frame ->
                            frame.getMethod().getType().getName().contains("HikariPool"))) pool++;
                }
            }
        }
        System.out.printf("epoch=%.6f to %.6f samples=%d parks=%d hikariParks=%d%n", start,end,n,parks,pool);
        methods.entrySet().stream().sorted(Map.Entry.comparingByValue(Comparator.reverseOrder()))
                .limit(20).forEach(System.out::println);
    }
}

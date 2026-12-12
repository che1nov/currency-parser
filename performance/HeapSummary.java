import java.io.File;
import java.util.Comparator;
import org.graalvm.visualvm.lib.jfluid.heap.HeapFactory;
import org.graalvm.visualvm.lib.jfluid.heap.JavaClass;

/** VisualVM heap engine, class histogram without object contents. */
public class HeapSummary {
    public static void main(String[] args) throws Exception {
        var heap = HeapFactory.createHeap(new File(args[0]));
        heap.getAllClasses().stream().sorted(Comparator.comparingLong(JavaClass::getAllInstancesSize).reversed())
                .limit(12).forEach(c -> System.out.printf("%s %d %d%n",
                        c.getName(), c.getInstancesCount(), c.getAllInstancesSize()));
    }
}

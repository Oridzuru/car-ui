package o;
import java.util.*;
/** Test-only boundary double: records shell requests; no ADB or device access. */
public abstract class na {
 public static final List<String> commands=Collections.synchronizedList(new ArrayList<>());
 public static volatile RuntimeException failure;
 public static volatile String result="Status: ok";
 public static String execAdbCmd(String command,int timeout){commands.add(command);if(failure!=null)throw failure;return result;}
}

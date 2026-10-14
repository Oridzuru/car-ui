package o;
import java.util.*;
/** Test-only boundary double: records shell requests; no ADB or device access. */
public abstract class na {
 public static final List<String> commands=Collections.synchronizedList(new ArrayList<>());
 public static String execAdbCmd(String command,int timeout){commands.add(command);return "Status: ok";}
}

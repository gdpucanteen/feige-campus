import java.time.*;
import java.time.format.*;
public class T {
  public static void main(String[] a) {
    String[] ss = {"26-09-01 10:00:00", "2026-09-01 10:00:00 ", " 2026-09-01 10:00:00", "2026-09-01\t10:00:00", "2026-09-01 100000", "2026/09/01 10:00:00"};
    for (String s : ss) {
      try { System.out.println("iso OK: [" + s + "] -> " + LocalDateTime.parse(s.replace(" ","T"))); } catch (Exception e) { System.out.println("iso FAIL: [" + s + "]"); }
    }
    for (String s : ss) {
      try { System.out.println("pat OK: [" + s + "] -> " + LocalDateTime.parse(s, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))); } catch (Exception e) { System.out.println("pat FAIL: [" + s + "]"); }
    }
  }
}
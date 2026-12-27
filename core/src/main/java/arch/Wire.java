package arch;

import java.nio.*;
import java.nio.charset.*;
import java.util.*;

public record Wire(UUID id, String op, List<String> fields) {
  public static final String CHANNEL = "archipelago:atlas";
  public static final int MAX = 24576;

  public static Wire request(String op, String... fields) {
    return new Wire(UUID.randomUUID(), op, List.of(fields));
  }

  public byte[] bytes() {
    if (fields.size() > 40 || !op.matches("[A-Z_]{1,32}")) throw new IllegalArgumentException();
    for (String s : fields)
      if (s.codePoints().anyMatch(Character::isISOControl)) throw new IllegalArgumentException();
    byte[] raw =
        ("2\t" + id + "\t" + op + (fields.isEmpty() ? "" : "\t" + String.join("\t", fields)))
            .getBytes(StandardCharsets.UTF_8);
    if (raw.length > MAX) throw new IllegalArgumentException();
    return raw;
  }

  public static Wire decode(byte[] bytes) {
    if (bytes.length > MAX) throw new IllegalArgumentException();
    try {
      String[] a =
          StandardCharsets.UTF_8
              .newDecoder()
              .decode(ByteBuffer.wrap(bytes))
              .toString()
              .split("\t", 44);
      if (a.length < 3 || a.length > 43 || !a[0].equals("2"))
        throw new IllegalArgumentException("INCOMPATIBLE");
      var w = new Wire(UUID.fromString(a[1]), a[2], List.of(a).subList(3, a.length));
      if (!Arrays.equals(bytes, w.bytes())) throw new IllegalArgumentException();
      return w;
    } catch (CharacterCodingException e) {
      throw new IllegalArgumentException();
    }
  }

  public String get(int n) {
    return fields.get(n);
  }
}

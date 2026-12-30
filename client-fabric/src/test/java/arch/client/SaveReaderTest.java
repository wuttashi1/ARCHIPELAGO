package arch.client;

import static org.junit.jupiter.api.Assertions.*;

import arch.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;

class SaveReaderTest {
  @Test
  void readClosedWorld() throws Exception {
    String path = System.getenv("ARCH_TEST_SAVE");
    Assumptions.assumeTrue(path != null);
    var world = Path.of(path);
    String id = world.getFileName().toString().substring("ARCH-VanillaNether-26.2-".length());
    try (var f =
        new DataInputStream(
            Files.newInputStream(
                world.getParent().getParent().resolve("archipelago/" + id + ".relief")))) {
      assertEquals(Packs.PROFILE.fingerprint(), f.readUTF());
      var spec = Spec.read(f.readUTF());
      var from = new Relief.Origin(f.readInt(), f.readInt());
      byte[] data = f.readAllBytes();
      var relief = new Relief(spec, Relief.unpack(spec.size(), data));
      var archive = new SaveReader(relief, from).read(world);
      byte[] enc = archive.encode(spec.size());
      var copy = Cargo.decode(enc, spec.size());
      System.out.println(
          "ARCHIVE "
              + copy.buildings.size()
              + " omitted "
              + copy.omitted
              + " states "
              + copy.palette.size()
              + " tiles "
              + copy.buildings.stream().mapToInt(b -> b.tiles().size()).sum()
              + " bytes "
              + enc.length);
      assertEquals(archive.buildings.size(), copy.buildings.size());
      if (System.getenv("ARCH_EXPECT_COUNT") != null)
        assertEquals(Integer.parseInt(System.getenv("ARCH_EXPECT_COUNT")), copy.buildings.size());
      if (System.getenv("ARCH_TEST_OUT") != null)
        try (var out =
            new DataOutputStream(Files.newOutputStream(Path.of(System.getenv("ARCH_TEST_OUT"))))) {
          out.writeUTF(spec.encode());
          out.writeInt(from.x());
          out.writeInt(from.z());
          out.writeInt(data.length);
          out.write(data);
          out.write(enc);
        }
    }
  }
}

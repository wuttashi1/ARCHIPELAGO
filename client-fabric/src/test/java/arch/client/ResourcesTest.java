package arch.client;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonParser;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class ResourcesTest {
  @Test
  void languages() throws Exception {
    Set<String> keys = null;
    for (String code : List.of("en_us", "ru_ru", "uk_ua", "de_de")) {
      var json =
          JsonParser.parseString(
                  Files.readString(
                      Path.of("src/main/resources/assets/archipelago/lang", code + ".json")))
              .getAsJsonObject();
      assertTrue(json.size() > 45);
      if (keys != null) assertEquals(keys, json.keySet());
      keys = json.keySet();
      for (String key : keys) assertFalse(json.get(key).getAsString().isBlank());
    }
  }

  @Test
  void metadata() throws Exception {
    var meta =
        JsonParser.parseString(Files.readString(Path.of("src/main/resources/fabric.mod.json")))
            .getAsJsonObject();
    assertEquals("client", meta.get("environment").getAsString());
    assertEquals("26.2", meta.getAsJsonObject("depends").get("minecraft").getAsString());
    assertFalse(meta.toString().contains("GameChecks"));
  }
}

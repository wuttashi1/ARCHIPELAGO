package arch.addons;

import static org.junit.jupiter.api.Assertions.*;

import arch.*;
import arch.server.IslandNewsEvent.*;
import com.google.gson.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

class RadioTest {
  @Test
  void incoming() {
    var m =
        JsonParser.parseString(
                """
                 {"channel_id":"100","type":0,"author":{"id":"222","username":"pilot"},"content":"<@!123> Привет, море!"}
                """)
            .getAsJsonObject();
    assertTrue(RadioWire.incoming(m, "100", "123", true).endsWith("Привет, море!"));
    assertTrue(RadioWire.incoming(m, "100", "222", false).isBlank());
    assertTrue(RadioWire.incoming(m, "101", "123", false).isBlank());
    for (String rejected :
        new String[] {"не для игры", "", "<@123> /op pilot", "<@1234> bad", "<@!123>"}) {
      m.addProperty("content", rejected);
      assertTrue(RadioWire.incoming(m, "100", "123", true).isBlank());
    }
    m.addProperty("content", "<@123> §a @everyone\nHello");
    var line = RadioWire.incoming(m, "100", "123", true);
    assertFalse(line.contains("§a") || line.contains("\n") || line.contains("@everyone"));
    m.getAsJsonObject("author").addProperty("bot", true);
    assertTrue(RadioWire.incoming(m, "100", "123", true).isBlank());
    m.getAsJsonObject("author").remove("bot");
    m.addProperty("webhook_id", "1");
    assertTrue(RadioWire.incoming(m, "100", "123", true).isBlank());
  }

  @Test
  void news() throws Exception {
    int n = 150;
    byte[] raw = new byte[2 * n * n];
    for (int k = 0; k < n * n; k++) {
      raw[2 * k] = 45;
      raw[2 * k + 1] = 16;
    }
    var s =
        new Relief(Spec.basic(111, n, "Астра"), raw).map(UUID.randomUUID(), 42, "stamp", 0, 0, 63);
    for (Kind kind : Kind.values()) {
      Story story =
          new Story(
              kind, s.id(), "Астра", "captain", "pilot", n, s.area(), s.minY(), s.maxY(), 1,
              s.chart());
      var card = IslandPost.card(story, true);
      var data = RadioWire.payload(card, "4332");
      var body = new String(data.body(), StandardCharsets.UTF_8);
      assertTrue(
          body.contains("Астра")
              && body.contains("allowed_mentions")
              && body.contains("enforce_nonce"));
      assertFalse(body.contains(s.id().toString()));
      if (kind == Kind.FOUNDED) {
        assertEquals(272, ImageIO.read(new ByteArrayInputStream(card.png())).getWidth());
        assertTrue(body.contains("files[0]") && body.contains("attachment://island.png"));
        assertTrue(data.mime().startsWith("multipart/form-data"));
        assertNull(IslandPost.card(story, false).png());
      } else assertNull(card.png());
    }
  }

  @Test
  void chat() throws Exception {
    var data = RadioWire.payload(new HarbourRadio.Card("", "@everyone", 0, null), "123");
    var obj =
        JsonParser.parseString(new String(data.body(), StandardCharsets.UTF_8)).getAsJsonObject();
    assertEquals(0, obj.getAsJsonObject("allowed_mentions").getAsJsonArray("parse").size());
    assertEquals("123", obj.get("nonce").getAsString());
    assertTrue(obj.get("enforce_nonce").getAsBoolean());
  }
}

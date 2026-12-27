package arch.addons;

import com.google.gson.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;

public final class RadioWire {
  static final Gson JSON = new Gson();

  public static String safe(String value, int max) {
    String s =
        value
            .replaceAll("[\\p{Cc}\\p{Cf}§]", " ")
            .strip()
            .replace("@", "＠")
            .replace("<", "‹")
            .replace(">", "›");
    return s.substring(0, s.offsetByCodePoints(0, Math.min(max, s.codePointCount(0, s.length()))));
  }

  static String incoming(JsonObject m, String channel, String own, boolean mentionOnly) {
    if (!channel.equals(m.get("channel_id").getAsString()) || m.has("webhook_id")) return "";
    var a = m.getAsJsonObject("author");
    if (a == null
        || a.has("bot") && a.get("bot").getAsBoolean()
        || a.get("id").getAsString().equals(own)) return "";
    int type = m.get("type").getAsInt();
    if (type != 0 && type != 19) return "";
    String text = m.get("content").getAsString();
    String tag = "<@" + own + ">", nick = "<@!" + own + ">";
    if (mentionOnly && !text.contains(tag) && !text.contains(nick)) return "";
    String msg = safe(text.replace(tag, "").replace(nick, ""), 240);
    if (msg.isEmpty() || msg.startsWith("/")) return "";
    return "§9[Discord] §b" + safe(a.get("username").getAsString(), 32) + " §8› §f" + msg;
  }

  record Data(String mime, byte[] body) {}

  static Data payload(HarbourRadio.Card card, String nonce) throws IOException {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("allowed_mentions", Map.of("parse", List.of(), "replied_user", false));
    body.put("nonce", nonce);
    body.put("enforce_nonce", true);
    if (card.title().isEmpty()) body.put("content", card.text());
    else {
      Map<String, Object> embed = new LinkedHashMap<>();
      embed.put("title", card.title());
      embed.put("description", card.text());
      embed.put("color", card.color());
      embed.put("timestamp", Instant.now().toString());
      embed.put("footer", Map.of("text", "ARCHIPELAGO   •   Бортовой журнал"));
      if (card.png() != null) {
        embed.put("thumbnail", Map.of("url", "attachment://island.png"));
        body.put(
            "attachments",
            List.of(Map.of("id", 0, "filename", "island.png", "description", "Рельеф острова")));
      }
      body.put("embeds", List.of(embed));
    }
    String json = JSON.toJson(body);
    if (card.png() == null)
      return new Data("application/json", json.getBytes(StandardCharsets.UTF_8));
    String b = "arch-" + nonce;
    var out = new ByteArrayOutputStream();
    out.write(
        ("--"
                + b
                + "\r\n"
                + "Content-Disposition: form-data; name=\"payload_json\"\r\n"
                + "Content-Type: application/json\r\n\r\n"
                + json
                + "\r\n--"
                + b
                + "\r\n"
                + "Content-Disposition: form-data; name=\"files[0]\"; filename=\"island.png\"\r\n"
                + "Content-Type: image/png\r\n\r\n")
            .getBytes(StandardCharsets.UTF_8));
    out.write(card.png());
    out.write(("\r\n--" + b + "--\r\n").getBytes(StandardCharsets.US_ASCII));
    return new Data("multipart/form-data; boundary=" + b, out.toByteArray());
  }
}

package io.github.furlanettoeduardo.radar.api.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.furlanettoeduardo.radar.domain.matching.MatchReason;
import io.github.furlanettoeduardo.radar.domain.matching.RuleId;
import io.github.furlanettoeduardo.radar.domain.matching.RuleOutcome;
import java.util.ArrayList;
import java.util.List;

/**
 * A breakdown to JSON and back, one object per rule.
 *
 * <p>Written by hand rather than by annotating the domain: the domain has no Jackson, and its
 * sealed outcomes differ in their fields. Each object names its outcome, so reading it back cannot
 * guess. A stored breakdown that no longer reads is an exception, because a silently emptied
 * explanation would show a user a score with nothing behind it.
 */
final class ReasonsJson {

  private static final ObjectMapper JSON = new ObjectMapper();

  private ReasonsJson() {}

  static String write(List<MatchReason> reasons) {
    ArrayNode array = JSON.createArrayNode();
    for (MatchReason reason : reasons) {
      ObjectNode node = array.addObject();
      node.put("rule", reason.rule().name());
      node.put("points", reason.points());
      switch (reason.outcome()) {
        case RuleOutcome.Contributed contributed -> {
          node.put("outcome", "CONTRIBUTED");
          node.put("strength", contributed.strength());
          node.put("reason", contributed.reason());
        }
        case RuleOutcome.Silent silent -> {
          node.put("outcome", "SILENT");
          node.put("reason", silent.reason());
        }
        case RuleOutcome.Unavailable unavailable -> {
          node.put("outcome", "UNAVAILABLE");
          node.put("reason", unavailable.reason());
        }
        case RuleOutcome.Pending pending -> {
          node.put("outcome", "PENDING");
          node.put("reason", pending.reason());
        }
        case RuleOutcome.Disqualified disqualified -> {
          node.put("outcome", "DISQUALIFIED");
          node.put("reason", disqualified.reason());
        }
      }
    }
    return array.toString();
  }

  static List<MatchReason> read(String json) {
    JsonNode array;
    try {
      array = JSON.readTree(json);
    } catch (JsonProcessingException unreadable) {
      throw new IllegalStateException("a stored breakdown is not JSON", unreadable);
    }
    if (array == null || !array.isArray()) {
      throw new IllegalStateException("a stored breakdown is not a list");
    }
    List<MatchReason> reasons = new ArrayList<>();
    for (JsonNode node : array) {
      String reason = required(node, "reason").asText();
      String kind = required(node, "outcome").asText();
      RuleOutcome outcome =
          switch (kind) {
            case "CONTRIBUTED" ->
                new RuleOutcome.Contributed(required(node, "strength").asDouble(), reason);
            case "SILENT" -> new RuleOutcome.Silent(reason);
            case "UNAVAILABLE" -> new RuleOutcome.Unavailable(reason);
            case "PENDING" -> new RuleOutcome.Pending(reason);
            case "DISQUALIFIED" -> new RuleOutcome.Disqualified(reason);
            default ->
                throw new IllegalStateException(
                    "a stored breakdown names an unknown outcome: " + kind);
          };
      reasons.add(
          new MatchReason(
              RuleId.valueOf(required(node, "rule").asText()),
              outcome,
              required(node, "points").asInt()));
    }
    return reasons;
  }

  /** A field that is missing is an error: defaulting it to zero would explain a score wrongly. */
  private static JsonNode required(JsonNode node, String field) {
    JsonNode value = node.get(field);
    if (value == null || value.isNull()) {
      throw new IllegalStateException("a stored reason has no " + field + ": " + node);
    }
    return value;
  }
}

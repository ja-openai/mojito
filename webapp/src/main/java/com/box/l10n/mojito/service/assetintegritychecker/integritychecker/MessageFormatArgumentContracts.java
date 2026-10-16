package com.box.l10n.mojito.service.assetintegritychecker.integritychecker;

import com.ibm.icu.text.MessagePattern;
import com.ibm.icu.text.MessagePattern.ArgType;
import com.ibm.icu.text.MessagePattern.Part;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Conservative proof that moving arguments across ICU branches preserves their requirements. */
final class MessageFormatArgumentContracts {

  private MessageFormatArgumentContracts() {}

  static boolean permitsRelocation(String source, String target) {
    try {
      Message sourceContract = parse(source);
      Message targetContract = parse(target);
      return !sourceContract.selectors.isEmpty() && matches(sourceContract, targetContract);
    } catch (IllegalArgumentException exception) {
      // Unsupported or oversized contracts cannot bypass the existing top-level checks.
      return false;
    }
  }

  private static Message parse(String text) {
    MessagePattern pattern = new MessagePattern(text);
    if (pattern.countParts() > 20000) {
      throw new IllegalArgumentException("Argument contract size limit exceeded");
    }
    Set<String> pluralArguments = new HashSet<>();
    for (int i = 0; i < pattern.countParts(); i++) {
      Part part = pattern.getPart(i);
      if (part.getType() == Part.Type.ARG_START && part.getArgType().hasPluralStyle()) {
        pluralArguments.add(pattern.getSubstring(pattern.getPart(i + 1)));
      }
    }
    for (int i = 0; i < pattern.countParts(); i++) {
      Part part = pattern.getPart(i);
      if (part.getType() == Part.Type.ARG_START
          && part.getArgType() == ArgType.SIMPLE
          && pluralArguments.contains(pattern.getSubstring(pattern.getPart(i + 1)))) {
        // ICU can use a control argument's formatter inside a branch to choose the plural
        // category. Hoisting it can change that selection even when its leaf contract matches.
        throw new IllegalArgumentException("Formatted plural control arguments are unsupported");
      }
    }
    return parseMessage(pattern, 0, null, 0);
  }

  private static Message parseMessage(
      MessagePattern pattern, int start, Argument pluralNumber, int depth) {
    if (depth > 32) {
      throw new IllegalArgumentException("Argument contract nesting limit exceeded");
    }
    Message message = new Message(new HashMap<>(), new LinkedHashMap<>());
    int limit = pattern.getLimitPartIndex(start);
    for (int i = start + 1; i < limit; i++) {
      Part part = pattern.getPart(i);
      if (part.getType() == Part.Type.REPLACE_NUMBER && pluralNumber != null) {
        message.arguments.merge(pluralNumber, 1, Integer::sum);
      } else if (part.getType() == Part.Type.ARG_START) {
        String name = pattern.getSubstring(pattern.getPart(i + 1));
        ArgType type = part.getArgType();
        int argumentLimit = pattern.getLimitPartIndex(i);
        if (type == ArgType.NONE || type == ArgType.SIMPLE) {
          String format = type.name();
          String style = "";
          if (type == ArgType.SIMPLE) {
            format += ":" + pattern.getSubstring(pattern.getPart(i + 2)).toLowerCase(Locale.ROOT);
            if (i + 3 < argumentLimit) {
              style = pattern.getSubstring(pattern.getPart(i + 3));
            }
          }
          message.arguments.merge(new Argument(name, format, style), 1, Integer::sum);
        } else {
          if (type == ArgType.CHOICE) {
            throw new IllegalArgumentException("Choice contracts are unsupported");
          }
          double offset = type.hasPluralStyle() ? pattern.getPluralOffset(i + 2) : 0;
          Selector selector = new Selector(name, type, offset);
          Map<String, Message> branches = new LinkedHashMap<>();
          String key = null;
          for (int j = i + 2; j < argumentLimit; j++) {
            Part branchPart = pattern.getPart(j);
            if (branchPart.getType() == Part.Type.ARG_SELECTOR) {
              key = pattern.getSubstring(branchPart);
            } else if (branchPart.getType().hasNumericValue()
                && key != null
                && key.startsWith("=")) {
              key = "=" + pattern.getNumericValue(branchPart);
            } else if (branchPart.getType() == Part.Type.MSG_START) {
              Argument number =
                  type.hasPluralStyle()
                      ? new Argument(name, "#", Double.toString(offset))
                      : pluralNumber;
              Message branch = parseMessage(pattern, j, number, depth + 1);
              if (key == null || branches.putIfAbsent(key, branch) != null) {
                throw new IllegalArgumentException("Duplicate or missing selector");
              }
              key = null;
              j = pattern.getLimitPartIndex(j);
            }
          }
          hoistCommonArguments(message, branches);
          message.selectors.computeIfAbsent(selector, ignored -> new ArrayList<>()).add(branches);
        }
        i = argumentLimit;
      }
    }
    return message;
  }

  /** Hoist only the multiset intersection: an argument must occur on every path. */
  private static void hoistCommonArguments(Message parent, Map<String, Message> branches) {
    Map<Argument, Integer> common = null;
    for (Message branch : branches.values()) {
      if (common == null) {
        common = new HashMap<>(branch.arguments);
      } else {
        common.replaceAll(
            (argument, count) -> Math.min(count, branch.arguments.getOrDefault(argument, 0)));
        common.values().removeIf(count -> count == 0);
      }
    }
    if (common != null) {
      for (var entry : common.entrySet()) {
        parent.arguments.merge(entry.getKey(), entry.getValue(), Integer::sum);
        for (Message branch : branches.values()) {
          branch.arguments.compute(
              entry.getKey(),
              (argument, count) ->
                  count.equals(entry.getValue()) ? null : count - entry.getValue());
        }
      }
    }
  }

  private static boolean matches(Message source, Message target) {
    if (!source.arguments.equals(target.arguments)
        || !source.selectors.keySet().equals(target.selectors.keySet())) {
      return false;
    }
    for (var entry : source.selectors.entrySet()) {
      List<Map<String, Message>> expected = entry.getValue();
      List<Map<String, Message>> actual = target.selectors.get(entry.getKey());
      if (expected.size() != actual.size()) {
        return false;
      }
      // Repeated occurrences retain their independent scopes, as in the existing ICU evaluator.
      for (int i = 0; i < expected.size(); i++) {
        if (!matchesBranches(entry.getKey().type, expected.get(i), actual.get(i))) {
          return false;
        }
      }
    }
    return true;
  }

  private static boolean matchesBranches(
      ArgType type, Map<String, Message> source, Map<String, Message> target) {
    if (type == ArgType.SELECT && !source.keySet().equals(target.keySet())) {
      return false;
    }
    if (type.hasPluralStyle()) {
      // The same keyword selects different numbers in different locales. Without locale
      // context, only uniform category contracts prove that relocation preserves each path.
      for (var entry : source.entrySet()) {
        if (!entry.getKey().startsWith("=") && !entry.getValue().equals(source.get("other"))) {
          return false;
        }
      }
    }
    for (var entry : source.entrySet()) {
      if (entry.getKey().startsWith("=") && !target.containsKey(entry.getKey())) {
        return false;
      }
      if (!matches(entry.getValue(), target.getOrDefault(entry.getKey(), target.get("other")))) {
        return false;
      }
    }
    for (var entry : target.entrySet()) {
      // Shared branches were already compared above; visiting them twice multiplies work at
      // every nesting level, even for a chain of single-branch selects.
      if (!source.containsKey(entry.getKey())) {
        if (entry.getKey().startsWith("=")) {
          // Exact numbers override category selection. Without source locale rules, a new exact
          // branch must preserve every possible source category's argument requirements.
          for (var sourceBranch : source.entrySet()) {
            if (!sourceBranch.getKey().startsWith("=")
                && !matches(sourceBranch.getValue(), entry.getValue())) {
              return false;
            }
          }
        } else if (!matches(source.get("other"), entry.getValue())) {
          return false;
        }
      }
    }
    return true;
  }

  private record Argument(String name, String type, String style) {}

  private record Selector(String name, ArgType type, double offset) {}

  private record Message(
      Map<Argument, Integer> arguments, Map<Selector, List<Map<String, Message>>> selectors) {}
}

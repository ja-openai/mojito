package com.box.l10n.mojito.service.assetintegritychecker.integritychecker;

import com.ibm.icu.text.MessagePattern;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Checks that there are the same HTML tags in the source and target content. It checks all
 * HTML-style elements within the string - eg. <b>, <i>, <u>, <span>, <div>, etc. See
 * https://developer.android.com/guide/topics/resources/string-resource.html#FormattingAndStyling
 *
 * @author jyi
 */
public class HtmlTagIntegrityChecker extends RegexIntegrityChecker {

  // HTML void elements can omit the trailing slash; explicit closing tags imply rich-text pairs.
  private static final Pattern VOID_ELEMENT_START =
      Pattern.compile(
          "^<(area|base|br|col|embed|hr|img|input|link|meta|param|source|track|wbr)(?:\\s|/?>)",
          Pattern.CASE_INSENSITIVE);

  private static final int MAX_MESSAGE_BRANCHES = 128;

  /** logger */
  static Logger logger = LoggerFactory.getLogger(HtmlTagIntegrityChecker.class);

  @Override
  public String getRegex() {
    return "(<[a-zA-Z][\\w-]*(\\s+[\\w:-]+(\\s*=\\s*('([^']*?)'|\"([^\"]*?)\"))?)*\\s*/?>|<\\/[a-zA-Z][\\w-]*>)";
  }

  @Override
  public void check(String sourceContent, String targetContent) throws IntegrityCheckException {
    logger.debug("Get Html tags of the target");
    List<String> targetHtmlTags = getHtmlTags(targetContent);
    logger.debug("Target Html tags: {}", targetHtmlTags);

    logger.debug("Get Html tags of the source");
    List<String> sourceHtmlTags = getHtmlTags(sourceContent);
    logger.debug("Source Html tags: {}", sourceHtmlTags);

    Set<String> closingTags = closingTags(targetHtmlTags);
    if (!IcuPluralBranches.compareTags(
        sourceContent,
        targetContent,
        getPattern(),
        closingTags,
        this::checkTagCounts,
        this::checkIcuBranches)) {
      checkTagCounts(sourceHtmlTags, targetHtmlTags);
      checkOrder(targetHtmlTags, new ArrayList<>(), closingTags);
    }

    logger.debug("Ad-hoc checks");
    checkDoubleAnnotationElements(sourceContent, targetContent);
  }

  private void checkTagCounts(List<String> sourceHtmlTags, List<String> targetHtmlTags) {
    checkTagCounts(getTagCounts(sourceHtmlTags), getTagCounts(targetHtmlTags));
  }

  private Map<String, Long> getTagCounts(List<String> tags) {
    return tags.stream().collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));
  }

  private void checkTagCounts(Map<String, Long> sourceTagCount, Map<String, Long> targetTagCount) {
    if (!sourceTagCount.equals(targetTagCount)) {
      StringBuilder differences = new StringBuilder();

      Set<String> allTags = new HashSet<>();
      allTags.addAll(sourceTagCount.keySet());
      allTags.addAll(targetTagCount.keySet());

      for (String tag : allTags) {
        Long sourceCount = sourceTagCount.getOrDefault(tag, 0L);
        Long targetCount = targetTagCount.getOrDefault(tag, 0L);
        if (sourceCount > targetCount) {
          differences.append(
              String.format("Target is missing %d tag(s) '%s'%n", sourceCount - targetCount, tag));
        } else if (sourceCount < targetCount) {
          differences.append(
              String.format("Target has extra %d tag(s) '%s'%n", targetCount - sourceCount, tag));
        }
      }
      throw new HtmlTagIntegrityCheckerException(
          "HTML tag counts in source and target are different:\n" + differences.toString().trim());
    }
  }

  /**
   * Locale-specific plural branches may repeat or share markup. Only relax raw counting when every
   * source path has the same inventory; each target path must preserve that inventory
   * independently. The caller first verifies matching ICU arguments and selectors. Differing source
   * inventories or paths that cannot be expanded use the corresponding-branch comparison.
   */
  private boolean checkIcuBranches(String source, String target) {
    List<String> sourceBranches = getMessageBranches(source);
    if (sourceBranches == null) {
      return false;
    }
    List<String> targetBranches = getMessageBranches(target);
    if (targetBranches == null) {
      return false;
    }

    Map<String, Long> expected = getTagCounts(getHtmlTags(sourceBranches.get(0)));
    for (String branch : sourceBranches) {
      List<String> tags = getHtmlTags(branch);
      if (!expected.equals(getTagCounts(tags)) || !isValidTagOrder(tags, true)) {
        return false;
      }
    }
    for (String branch : targetBranches) {
      List<String> tags = getHtmlTags(branch);
      checkTagCounts(expected, getTagCounts(tags));
      if (!isValidTagOrder(tags, true)) {
        throw new HtmlTagIntegrityCheckerException("HTML tags in target are not in valid order");
      }
    }
    return true;
  }

  private List<String> getMessageBranches(String message) {
    if (message == null || !message.contains("{") || !message.contains("<")) {
      return null;
    }
    try {
      MessagePattern pattern = new MessagePattern(message);
      List<MatchResult> htmlTags = getPattern().matcher(message).results().toList();
      boolean hasBranches = false;
      for (int i = 0; i < pattern.countParts(); i++) {
        MessagePattern.Part part = pattern.getPart(i);
        if (part.getType() == MessagePattern.Part.Type.ARG_START) {
          if (part.getArgType() == MessagePattern.ArgType.CHOICE) {
            return null;
          }
          if (isBranchArgument(part)) {
            // Attributes are checked as exact tag spellings, including embedded ICU syntax.
            if (htmlTags.stream()
                .anyMatch(tag -> tag.start() < part.getIndex() && part.getIndex() < tag.end())) {
              return null;
            }
            hasBranches = true;
          }
        }
      }
      return hasBranches ? expandMessage(pattern, 0, 0) : null;
    } catch (IllegalArgumentException exception) {
      return null;
    }
  }

  private boolean isBranchArgument(MessagePattern.Part part) {
    return part.getArgType() == MessagePattern.ArgType.PLURAL
        || part.getArgType() == MessagePattern.ArgType.SELECTORDINAL
        || part.getArgType() == MessagePattern.ArgType.SELECT;
  }

  private List<String> expandMessage(MessagePattern pattern, int messageStart, int depth) {
    if (depth > 32) {
      throw new IllegalArgumentException("Too many nested ICU message branches");
    }
    String message = pattern.getPatternString();
    int messageLimit = pattern.getLimitPartIndex(messageStart);
    int cursor = pattern.getPart(messageStart).getLimit();
    List<String> paths = List.of("");
    for (int i = messageStart + 1; i < messageLimit; i++) {
      MessagePattern.Part part = pattern.getPart(i);
      if (part.getType() != MessagePattern.Part.Type.ARG_START) {
        continue;
      }
      int argumentLimit = pattern.getLimitPartIndex(i);
      if (isBranchArgument(part)) {
        String prefix = message.substring(cursor, part.getIndex());
        Set<String> branches = new LinkedHashSet<>();
        for (int j = i + 1; j < argumentLimit; j++) {
          if (pattern.getPart(j).getType() == MessagePattern.Part.Type.MSG_START) {
            branches.addAll(expandMessage(pattern, j, depth + 1));
            if (branches.size() > MAX_MESSAGE_BRANCHES) {
              throw new IllegalArgumentException("Too many ICU message branches");
            }
            j = pattern.getLimitPartIndex(j);
          }
        }
        Set<String> expanded = new LinkedHashSet<>();
        for (String path : paths) {
          for (String branch : branches) {
            expanded.add(path + prefix + branch);
            if (expanded.size() > MAX_MESSAGE_BRANCHES) {
              throw new IllegalArgumentException("Too many ICU message branches");
            }
          }
        }
        paths = new ArrayList<>(expanded);
        cursor = pattern.getPart(argumentLimit).getLimit();
      }
      i = argumentLimit;
    }
    String suffix = message.substring(cursor, pattern.getPart(messageLimit).getIndex());
    return paths.stream().map(path -> path + suffix).toList();
  }

  /** Adhoc check to unblock. Eventually needs a better solution. */
  void checkDoubleAnnotationElements(String sourceContent, String targetContent) {
    String doubleAnnotationString = "<annotation <annotation";
    if (!sourceContent.contains(doubleAnnotationString)
        && targetContent.contains(doubleAnnotationString)) {
      throw new HtmlTagIntegrityCheckerException(
          "Target must not contain: '%s'".formatted(doubleAnnotationString));
    }
  }

  /**
   * Returns the HTML tags in the string.
   *
   * @param string
   * @return
   */
  List<String> getHtmlTags(String string) {
    List<String> tags = new ArrayList<>();

    if (string != null) {

      Matcher matcher = getPattern().matcher(string);

      while (matcher.find()) {
        tags.add(matcher.group());
      }
    }

    return tags;
  }

  public static boolean isValidTagOrder(List<String> tags) {
    return isValidTagOrder(tags, false);
  }

  private static boolean isValidTagOrder(List<String> tags, boolean requireBalanced) {
    try {
      List<String> stack = new ArrayList<>();
      checkOrder(tags, stack, closingTags(tags), requireBalanced);
      return !requireBalanced || stack.isEmpty();
    } catch (HtmlTagIntegrityCheckerException e) {
      return false;
    }
  }

  private static Set<String> closingTags(List<String> tags) {
    return tags.stream().filter(tag -> tag.startsWith("</")).collect(Collectors.toSet());
  }

  static void checkOrder(List<String> tags, List<String> stack, Set<String> closingTags) {
    checkOrder(tags, stack, closingTags, false);
  }

  private static void checkOrder(
      List<String> tags, List<String> stack, Set<String> closingTags, boolean requireExactName) {
    for (String tag : tags) {
      if (tag.startsWith("</")) {
        String name = tag.substring(2, tag.length() - 1);
        String opening = stack.isEmpty() ? null : stack.removeLast();
        if (opening == null
            || !(requireExactName ? opening.equals(name) : opening.startsWith(name))) {
          throw new HtmlTagIntegrityCheckerException("HTML tags in target are not in valid order");
        }
      } else {
        Matcher voidElement = VOID_ELEMENT_START.matcher(tag);
        if (!tag.endsWith("/>")
            && (!voidElement.find() || closingTags.contains("</" + voidElement.group(1) + ">"))) {
          int end = 1;
          while (end < tag.length()
              && tag.charAt(end) != '>'
              && !Character.isWhitespace(tag.charAt(end))) {
            end++;
          }
          stack.add(tag.substring(1, end));
        }
      }
    }
  }
}

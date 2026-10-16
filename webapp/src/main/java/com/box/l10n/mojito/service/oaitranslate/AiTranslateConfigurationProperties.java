package com.box.l10n.mojito.service.oaitranslate;

import com.box.l10n.mojito.quartz.QuartzSchedulerManager;
import com.box.l10n.mojito.service.blobstorage.Retention;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties("l10n.ai-translate")
public class AiTranslateConfigurationProperties {
  String openaiClientToken;
  String schedulerName = QuartzSchedulerManager.DEFAULT_SCHEDULER_NAME;
  String modelName = "gpt-5.6-sol";
  Map<String, String> relatedStringsTypeByRepository = new LinkedHashMap<>();
  boolean messageFormatValidationEnabled = false;
  PoolProperties pool = new PoolProperties();
  RetryProperties retry = new RetryProperties();
  NoBatchProperties noBatch = new NoBatchProperties();
  LineageProperties lineage = new LineageProperties();
  PricingProperties pricing = new PricingProperties();
  ResponsesProperties responses = new ResponsesProperties();

  public String getOpenaiClientToken() {
    return openaiClientToken;
  }

  public void setOpenaiClientToken(String openaiClientToken) {
    this.openaiClientToken = openaiClientToken;
  }

  public String getSchedulerName() {
    return schedulerName;
  }

  public void setSchedulerName(String schedulerName) {
    this.schedulerName = schedulerName;
  }

  public String getModelName() {
    return modelName;
  }

  public void setModelName(String modelName) {
    this.modelName = modelName;
  }

  public Map<String, String> getRelatedStringsTypeByRepository() {
    return relatedStringsTypeByRepository;
  }

  public void setRelatedStringsTypeByRepository(Map<String, String> overrides) {
    Map<String, String> normalized = new LinkedHashMap<>();
    overrides.forEach(
        (repositoryName, type) -> {
          if (repositoryName == null
              || repositoryName.isBlank()
              || type == null
              || type.isBlank()) {
            throw new IllegalArgumentException(
                "Repository context overrides require a name and mode");
          }
          normalized.put(
              repositoryName,
              AiTranslateRelatedStringsProvider.Type.fromString(type.trim()).name());
        });
    relatedStringsTypeByRepository = normalized;
  }

  /** Explicit requests, including NONE, take precedence over repository defaults. */
  public String resolveRelatedStringsType(String repositoryName, String requestedType) {
    String type =
        requestedType == null || requestedType.isBlank()
            ? relatedStringsTypeByRepository.getOrDefault(
                repositoryName, AiTranslateDefaults.RELATED_STRINGS_TYPE)
            : requestedType;
    return AiTranslateRelatedStringsProvider.Type.fromString(type.trim()).name();
  }

  /**
   * Enables ICU/MF2 candidate checks and their single repair attempt; import checks are separate.
   */
  public boolean isMessageFormatValidationEnabled() {
    return messageFormatValidationEnabled;
  }

  public void setMessageFormatValidationEnabled(boolean messageFormatValidationEnabled) {
    this.messageFormatValidationEnabled = messageFormatValidationEnabled;
  }

  public PoolProperties getPool() {
    return pool;
  }

  public void setPool(PoolProperties pool) {
    this.pool = pool;
  }

  public RetryProperties getRetry() {
    return retry;
  }

  public void setRetry(RetryProperties retry) {
    this.retry = retry;
  }

  public NoBatchProperties getNoBatch() {
    return noBatch;
  }

  public void setNoBatch(NoBatchProperties noBatch) {
    this.noBatch = noBatch;
  }

  public LineageProperties getLineage() {
    return lineage;
  }

  public void setLineage(LineageProperties lineage) {
    this.lineage = lineage;
  }

  public PricingProperties getPricing() {
    return pricing;
  }

  public void setPricing(PricingProperties pricing) {
    this.pricing = pricing;
  }

  public ResponsesProperties getResponses() {
    return responses;
  }

  public void setResponses(ResponsesProperties responses) {
    this.responses = responses;
  }

  public static class NoBatchProperties {
    TimeoutProperties timeout = new TimeoutProperties();
    Retention outputRetention = Retention.MIN_1_DAY;

    public TimeoutProperties getTimeout() {
      return timeout;
    }

    public void setTimeout(TimeoutProperties timeout) {
      this.timeout = timeout;
    }

    public Retention getOutputRetention() {
      return outputRetention;
    }

    public void setOutputRetention(Retention outputRetention) {
      this.outputRetention = outputRetention;
    }

    public static class TimeoutProperties {
      int baseSeconds = 15;
      int perAdditionalTextUnitSeconds = 2;
      int per1000SourceCharsSeconds = 2;
      int screenshotPenaltySeconds = 5;
      int minSeconds = 15;
      int maxSeconds = 300;
      double reasoningNoneMultiplier = 1.0;
      double reasoningLowMultiplier = 2.5;
      double reasoningMediumMultiplier = 4.0;
      double reasoningHighMultiplier = 6.0;
      double reasoningXhighMultiplier = 8.0;
      double reasoningMaxMultiplier = 12.0;

      public int getBaseSeconds() {
        return baseSeconds;
      }

      public void setBaseSeconds(int baseSeconds) {
        this.baseSeconds = baseSeconds;
      }

      public int getPerAdditionalTextUnitSeconds() {
        return perAdditionalTextUnitSeconds;
      }

      public void setPerAdditionalTextUnitSeconds(int perAdditionalTextUnitSeconds) {
        this.perAdditionalTextUnitSeconds = perAdditionalTextUnitSeconds;
      }

      public int getPer1000SourceCharsSeconds() {
        return per1000SourceCharsSeconds;
      }

      public void setPer1000SourceCharsSeconds(int per1000SourceCharsSeconds) {
        this.per1000SourceCharsSeconds = per1000SourceCharsSeconds;
      }

      public int getScreenshotPenaltySeconds() {
        return screenshotPenaltySeconds;
      }

      public void setScreenshotPenaltySeconds(int screenshotPenaltySeconds) {
        this.screenshotPenaltySeconds = screenshotPenaltySeconds;
      }

      public int getMinSeconds() {
        return minSeconds;
      }

      public void setMinSeconds(int minSeconds) {
        this.minSeconds = minSeconds;
      }

      public int getMaxSeconds() {
        return maxSeconds;
      }

      public void setMaxSeconds(int maxSeconds) {
        this.maxSeconds = maxSeconds;
      }

      public double getReasoningNoneMultiplier() {
        return reasoningNoneMultiplier;
      }

      public void setReasoningNoneMultiplier(double reasoningNoneMultiplier) {
        this.reasoningNoneMultiplier = reasoningNoneMultiplier;
      }

      public double getReasoningLowMultiplier() {
        return reasoningLowMultiplier;
      }

      public void setReasoningLowMultiplier(double reasoningLowMultiplier) {
        this.reasoningLowMultiplier = reasoningLowMultiplier;
      }

      public double getReasoningMediumMultiplier() {
        return reasoningMediumMultiplier;
      }

      public void setReasoningMediumMultiplier(double reasoningMediumMultiplier) {
        this.reasoningMediumMultiplier = reasoningMediumMultiplier;
      }

      public double getReasoningHighMultiplier() {
        return reasoningHighMultiplier;
      }

      public void setReasoningHighMultiplier(double reasoningHighMultiplier) {
        this.reasoningHighMultiplier = reasoningHighMultiplier;
      }

      public double getReasoningXhighMultiplier() {
        return reasoningXhighMultiplier;
      }

      public void setReasoningXhighMultiplier(double reasoningXhighMultiplier) {
        this.reasoningXhighMultiplier = reasoningXhighMultiplier;
      }

      public double getReasoningMaxMultiplier() {
        return reasoningMaxMultiplier;
      }

      public void setReasoningMaxMultiplier(double reasoningMaxMultiplier) {
        this.reasoningMaxMultiplier = reasoningMaxMultiplier;
      }

      public int applyReasoningEffortMultiplier(int timeoutSeconds, String reasoningEffort) {
        return (int) Math.ceil(timeoutSeconds * getReasoningEffortMultiplier(reasoningEffort));
      }

      private double getReasoningEffortMultiplier(String reasoningEffort) {
        if (reasoningEffort == null || reasoningEffort.isBlank()) {
          return reasoningNoneMultiplier;
        }
        return switch (reasoningEffort.trim().toLowerCase(Locale.ROOT)) {
          case "low" -> reasoningLowMultiplier;
          case "medium" -> reasoningMediumMultiplier;
          case "high" -> reasoningHighMultiplier;
          case "xhigh" -> reasoningXhighMultiplier;
          case "max" -> reasoningMaxMultiplier;
          default -> reasoningNoneMultiplier;
        };
      }
    }
  }

  public static class LineageProperties {
    boolean payloadStorageEnabled = true;

    public boolean isPayloadStorageEnabled() {
      return payloadStorageEnabled;
    }

    public void setPayloadStorageEnabled(boolean payloadStorageEnabled) {
      this.payloadStorageEnabled = payloadStorageEnabled;
    }
  }

  public static class PoolProperties {
    int maxConnections = 20;
    int maxPendingAcquires = 100;
    int acquireTimeoutSeconds = 1;

    public int getMaxConnections() {
      return maxConnections;
    }

    public void setMaxConnections(int maxConnections) {
      this.maxConnections = maxConnections;
    }

    public int getMaxPendingAcquires() {
      return maxPendingAcquires;
    }

    public void setMaxPendingAcquires(int maxPendingAcquires) {
      this.maxPendingAcquires = maxPendingAcquires;
    }

    public int getAcquireTimeoutSeconds() {
      return acquireTimeoutSeconds;
    }

    public void setAcquireTimeoutSeconds(int acquireTimeoutSeconds) {
      this.acquireTimeoutSeconds = acquireTimeoutSeconds;
    }
  }

  public static class PricingProperties {
    // Rough defaults for the current default model; keep raw token usage as the source of truth.
    double inputCostPerMillion = 5.0d;
    double cachedInputCostPerMillion = 0.5d;
    double outputCostPerMillion = 30.0d;

    public double getInputCostPerMillion() {
      return inputCostPerMillion;
    }

    public void setInputCostPerMillion(double inputCostPerMillion) {
      this.inputCostPerMillion = inputCostPerMillion;
    }

    public double getCachedInputCostPerMillion() {
      return cachedInputCostPerMillion;
    }

    public void setCachedInputCostPerMillion(double cachedInputCostPerMillion) {
      this.cachedInputCostPerMillion = cachedInputCostPerMillion;
    }

    public double getOutputCostPerMillion() {
      return outputCostPerMillion;
    }

    public void setOutputCostPerMillion(double outputCostPerMillion) {
      this.outputCostPerMillion = outputCostPerMillion;
    }
  }

  public static class ResponsesProperties {
    String reasoningEffort = "max";
    String textVerbosity = "low";
    String serviceTier = "default";

    public String getReasoningEffort() {
      return reasoningEffort;
    }

    public void setReasoningEffort(String reasoningEffort) {
      this.reasoningEffort = reasoningEffort;
    }

    public String getTextVerbosity() {
      return textVerbosity;
    }

    public void setTextVerbosity(String textVerbosity) {
      this.textVerbosity = textVerbosity;
    }

    public String getServiceTier() {
      return serviceTier;
    }

    public void setServiceTier(String serviceTier) {
      this.serviceTier = serviceTier;
    }
  }

  public static class RetryProperties {
    int maxAttempts = 5;
    int initialBackoffMillis = 500;
    int maxBackoffSeconds = 5;

    public int getMaxAttempts() {
      return maxAttempts;
    }

    public void setMaxAttempts(int maxAttempts) {
      this.maxAttempts = maxAttempts;
    }

    public int getInitialBackoffMillis() {
      return initialBackoffMillis;
    }

    public void setInitialBackoffMillis(int initialBackoffMillis) {
      this.initialBackoffMillis = initialBackoffMillis;
    }

    public int getMaxBackoffSeconds() {
      return maxBackoffSeconds;
    }

    public void setMaxBackoffSeconds(int maxBackoffSeconds) {
      this.maxBackoffSeconds = maxBackoffSeconds;
    }
  }
}

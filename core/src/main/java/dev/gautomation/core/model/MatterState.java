package dev.gautomation.core.model;

import com.fasterxml.jackson.annotation.JsonProperty;

public enum MatterState {
    @JsonProperty("solido") SOLID,
    @JsonProperty("liquido") LIQUID,
    @JsonProperty("gas") GAS
}

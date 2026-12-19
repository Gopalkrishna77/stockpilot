package com.stockpilot.identity;

import java.util.UUID;

public record OrganizationOption(UUID id, String name, Role role) {
}

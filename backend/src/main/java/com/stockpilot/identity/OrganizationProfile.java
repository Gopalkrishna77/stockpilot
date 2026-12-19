package com.stockpilot.identity;

/** The organisation's details, printed on purchase orders, and its defaults. */
public record OrganizationProfile(String name, String legalName, String email, String phone, String website,
		String taxNumber, String addressLine1, String addressLine2, String city, String region, String postalCode,
		String countryCode, String defaultCurrency, String timeZone, String purchaseOrderPrefix) {
}

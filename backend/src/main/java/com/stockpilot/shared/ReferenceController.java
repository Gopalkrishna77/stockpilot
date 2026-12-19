package com.stockpilot.shared;

import java.time.Duration;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.Currency;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.stockpilot.identity.CurrentMember;

/** Lists for drop-downs. They come from the same source the server validates against. */
@RestController
class ReferenceController {

	record Option(String code, String name) {
	}

	record ReferenceData(List<Option> countries, List<Option> currencies, List<String> timeZones) {
	}

	private static final ReferenceData DATA = build();

	@GetMapping("/api/v1/reference")
	ResponseEntity<ReferenceData> reference(CurrentMember member) {
		return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofDays(1)).cachePrivate()).body(DATA);
	}

	private static ReferenceData build() {
		Comparator<Option> byName = Comparator.comparing(Option::name);
		List<Option> countries = Stream.of(Locale.getISOCountries())
			.map(code -> new Option(code, Locale.of("", code).getDisplayCountry(Locale.ENGLISH)))
			.sorted(byName)
			.toList();
		List<Option> currencies = Currency.getAvailableCurrencies()
			.stream()
			.map(c -> new Option(c.getCurrencyCode(), c.getDisplayName(Locale.ENGLISH)))
			.sorted(Comparator.comparing(Option::code))
			.toList();
		List<String> zones = ZoneId.getAvailableZoneIds()
			.stream()
			.filter(z -> z.contains("/") && !z.startsWith("Etc/") && !z.startsWith("SystemV/"))
			.sorted()
			.toList();
		return new ReferenceData(countries, currencies, zones);
	}
}

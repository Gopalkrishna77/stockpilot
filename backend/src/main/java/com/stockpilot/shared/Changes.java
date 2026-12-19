package com.stockpilot.shared;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Which fields differ between two versions of a record, for the audit log. */
public final class Changes {

	private Changes() {
	}

	public static <R extends Record> List<String> between(R before, R after) {
		List<String> changed = new ArrayList<>();
		for (var component : before.getClass().getRecordComponents()) {
			try {
				// Records are often private to their module's package.
				var accessor = component.getAccessor();
				accessor.setAccessible(true);
				Object a = accessor.invoke(before);
				Object b = accessor.invoke(after);
				boolean same = a instanceof java.math.BigDecimal x && b instanceof java.math.BigDecimal y
						? x.compareTo(y) == 0 : Objects.equals(a, b);
				if (!same) {
					changed.add(component.getName());
				}
			}
			catch (ReflectiveOperationException ex) {
				throw new IllegalStateException(ex);
			}
		}
		return changed;
	}
}

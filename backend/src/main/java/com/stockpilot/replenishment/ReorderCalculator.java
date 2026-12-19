package com.stockpilot.replenishment;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * Works out how much to order for one product in one warehouse, and writes down each step.
 * Pure arithmetic; see docs/PRD.md section 5 and docs/FORECASTING.md section 6.
 *
 * <pre>
 * cover days       = lead time + review period
 * lead-time demand = forecast demand over the cover days
 * safety stock     = z × σ(weekly) × √(cover days ÷ 7)
 * reorder point    = lead-time demand + safety stock
 * position         = on hand + in transit + on order − reserved
 * order            = 0 when position ≥ reorder point; otherwise
 *                    reorder point + one review period of demand − position,
 *                    raised to the minimum order and rounded up to the order multiple
 * </pre>
 */
final class ReorderCalculator {

	enum Status {
		ORDER, ENOUGH, NO_FORECAST, NO_SUPPLIER, EXCLUDED
	}

	enum Method {
		FORECAST, MIN_MAX, NONE
	}

	record Input(String unit, int decimals, double[] weeklyForecast, Double sigmaWeekly, double serviceLevel,
			int reviewPeriodDays, Integer leadTimeDays, String supplierName, boolean leadTimeIsDefault,
			BigDecimal minOrderQty, BigDecimal orderMultiple, BigDecimal unitPrice, BigDecimal onHand,
			BigDecimal inTransit, BigDecimal onOrder, BigDecimal reserved, BigDecimal policyMin, BigDecimal policyMax,
			boolean excluded) {
	}

	record Step(String label, String detail) {
	}

	record Result(Status status, Method method, Double z, Integer coverDays, BigDecimal leadTimeDemand,
			BigDecimal reviewDemand, BigDecimal safetyStock, BigDecimal reorderPoint, BigDecimal position,
			BigDecimal rawQuantity, BigDecimal suggestedQuantity, List<Step> steps, String note) {
	}

	private ReorderCalculator() {
	}

	static Result calculate(Input in) {
		List<Step> steps = new ArrayList<>();
		String u = " " + in.unit();
		BigDecimal position = in.onHand().add(in.inTransit()).add(in.onOrder()).subtract(in.reserved());
		Step positionStep = new Step("Position",
				q(in.onHand()) + " on hand + " + q(in.inTransit()) + " in transit + " + q(in.onOrder()) + " on order − "
						+ q(in.reserved()) + " reserved = " + q(position) + u);

		if (in.excluded()) {
			return new Result(Status.EXCLUDED, Method.NONE, null, null, null, null, null, null, position, zero(), zero(),
					List.of(positionStep), "Set not to be reordered.");
		}
		if (in.leadTimeDays() == null) {
			return new Result(Status.NO_SUPPLIER, Method.NONE, null, null, null, null, null, null, position, zero(), zero(),
					List.of(positionStep),
					"No preferred supplier, so there is no lead time or order quantity to work from. Choose one on a supplier's page.");
		}
		boolean forecast = in.weeklyForecast() != null && in.weeklyForecast().length > 0 && in.sigmaWeekly() != null;
		boolean minMax = in.policyMin() != null && in.policyMax() != null;
		if (!forecast && !minMax) {
			return new Result(Status.NO_FORECAST, Method.NONE, null, null, null, null, null, null, position, zero(), zero(),
					List.of(positionStep),
					"No tested forecast for this item yet. Run a forecast, or set a minimum and maximum in its reorder rule.");
		}

		BigDecimal raw;
		Double z = null;
		Integer cover = null;
		BigDecimal leadDemand = null;
		BigDecimal reviewDemand = null;
		BigDecimal safety = null;
		BigDecimal reorderPoint;
		Method method;
		if (forecast) {
			method = Method.FORECAST;
			cover = in.leadTimeDays() + in.reviewPeriodDays();
			steps.add(new Step("Days to cover",
					"lead time " + in.leadTimeDays() + " days (" + in.supplierName()
							+ (in.leadTimeIsDefault() ? ", their usual" : "") + ") + review period "
							+ in.reviewPeriodDays() + " days = " + cover + " days"));
			leadDemand = qty(demandBetween(in.weeklyForecast(), 0, cover));
			steps.add(new Step("Forecast demand", "over those " + cover + " days: " + q(leadDemand) + u));
			z = inverseNormal(in.serviceLevel());
			safety = qty(z * in.sigmaWeekly() * Math.sqrt(cover / 7.0));
			steps.add(new Step("Safety stock",
					"z " + round(z, 3) + " (" + percent(in.serviceLevel()) + " service level) × σ "
							+ round(in.sigmaWeekly(), 2) + " a week (past forecast error) × √(" + cover + " ÷ 7) = "
							+ q(safety) + u));
			reorderPoint = leadDemand.add(safety);
			steps.add(new Step("Reorder point", q(leadDemand) + " + " + q(safety) + " = " + q(reorderPoint) + u));
			steps.add(positionStep);
			if (position.compareTo(reorderPoint) >= 0) {
				steps.add(new Step("Decision", q(position) + " is at or above " + q(reorderPoint) + ", so no order is needed yet"));
				return new Result(Status.ENOUGH, method, z, cover, leadDemand, null, safety, reorderPoint, position, zero(),
						zero(), steps, null);
			}
			reviewDemand = qty(demandBetween(in.weeklyForecast(), cover, cover + in.reviewPeriodDays()));
			BigDecimal target = reorderPoint.add(reviewDemand);
			raw = round(target.subtract(position), in.decimals());
			steps.add(new Step("Order up to",
					q(reorderPoint) + " + " + q(reviewDemand) + " (one review period of demand) = " + q(target) + u
							+ ", less the position " + q(position) + " = " + q(raw) + u));
		}
		else {
			method = Method.MIN_MAX;
			reorderPoint = in.policyMin();
			steps.add(new Step("Rule", "no tested forecast, so the manual minimum " + q(in.policyMin()) + " and maximum "
					+ q(in.policyMax()) + " are used"));
			steps.add(positionStep);
			if (position.compareTo(in.policyMin()) >= 0) {
				steps.add(new Step("Decision", q(position) + " is at or above the minimum, so no order is needed yet"));
				return new Result(Status.ENOUGH, method, null, null, null, null, null, reorderPoint, position, zero(), zero(),
						steps, null);
			}
			raw = round(in.policyMax().subtract(position), in.decimals());
			steps.add(new Step("Order up to", "the maximum " + q(in.policyMax()) + ", less the position " + q(position)
					+ " = " + q(raw) + u));
		}

		BigDecimal suggested = roundToTerms(raw, in.minOrderQty(), in.orderMultiple());
		steps.add(new Step("Supplier terms", "at least " + q(in.minOrderQty()) + ", in multiples of "
				+ q(in.orderMultiple()) + " → " + q(suggested) + u
				+ (in.unitPrice() == null ? "" : " at " + in.unitPrice().stripTrailingZeros().toPlainString() + " each")));
		return new Result(Status.ORDER, method, z, cover, leadDemand, reviewDemand, safety, reorderPoint, position, raw,
				suggested, steps, null);
	}

	/**
	 * Forecast demand between two days from now (start inclusive, end exclusive), spreading each
	 * week's forecast evenly over its 7 days. Beyond the forecast horizon the last week repeats.
	 */
	static double demandBetween(double[] weekly, int fromDay, int toDay) {
		double total = 0;
		for (int day = fromDay; day < toDay; day++) {
			int week = Math.min(day / 7, weekly.length - 1);
			total += weekly[week] / 7.0;
		}
		return total;
	}

	/** At least the minimum order, then up to the next whole multiple. */
	static BigDecimal roundToTerms(BigDecimal raw, BigDecimal minimum, BigDecimal multiple) {
		BigDecimal q = raw.max(minimum == null ? BigDecimal.ZERO : minimum);
		if (multiple != null && multiple.signum() > 0) {
			q = q.divide(multiple, 0, RoundingMode.CEILING).multiply(multiple);
		}
		return q.setScale(3, RoundingMode.UNNECESSARY);
	}

	/**
	 * The z-score for a service level: the inverse of the standard normal distribution.
	 * Peter Acklam's rational approximation, accurate to about 1.15e-9.
	 */
	static double inverseNormal(double p) {
		if (p <= 0 || p >= 1) {
			throw new IllegalArgumentException("Service level must be between 0 and 1");
		}
		double[] a = { -3.969683028665376e+01, 2.209460984245205e+02, -2.759285104469687e+02, 1.383577518672690e+02,
				-3.066479806614716e+01, 2.506628277459239e+00 };
		double[] b = { -5.447609879822406e+01, 1.615858368580409e+02, -1.556989798598866e+02, 6.680131188771972e+01,
				-1.328068155288572e+01 };
		double[] c = { -7.784894002430293e-03, -3.223964580411365e-01, -2.400758277161838e+00, -2.549732539343734e+00,
				4.374664141464968e+00, 2.938163982698783e+00 };
		double[] d = { 7.784695709041462e-03, 3.224671290700398e-01, 2.445134137142996e+00, 3.754408661907416e+00 };
		double low = 0.02425;
		if (p < low) {
			double q = Math.sqrt(-2 * Math.log(p));
			return (((((c[0] * q + c[1]) * q + c[2]) * q + c[3]) * q + c[4]) * q + c[5])
					/ ((((d[0] * q + d[1]) * q + d[2]) * q + d[3]) * q + 1);
		}
		if (p > 1 - low) {
			double q = Math.sqrt(-2 * Math.log(1 - p));
			return -(((((c[0] * q + c[1]) * q + c[2]) * q + c[3]) * q + c[4]) * q + c[5])
					/ ((((d[0] * q + d[1]) * q + d[2]) * q + d[3]) * q + 1);
		}
		double q = p - 0.5;
		double r = q * q;
		return (((((a[0] * r + a[1]) * r + a[2]) * r + a[3]) * r + a[4]) * r + a[5]) * q
				/ (((((b[0] * r + b[1]) * r + b[2]) * r + b[3]) * r + b[4]) * r + 1);
	}

	/** Quantities are kept to 3 decimal places, rounded half up. */
	private static BigDecimal qty(double v) {
		return BigDecimal.valueOf(v).setScale(3, RoundingMode.HALF_UP);
	}

	/** Up to the unit's decimal places: whole cases, or grams for kilograms. */
	private static BigDecimal round(BigDecimal v, int decimals) {
		return v.setScale(decimals, RoundingMode.CEILING).setScale(3, RoundingMode.UNNECESSARY);
	}

	private static BigDecimal zero() {
		return BigDecimal.ZERO.setScale(3);
	}

	/** A quantity for the written steps: 1 decimal place unless it is whole. */
	static String q(BigDecimal v) {
		BigDecimal one = v.setScale(1, RoundingMode.HALF_UP).stripTrailingZeros();
		return one.scale() < 0 ? one.setScale(0).toPlainString() : one.toPlainString();
	}

	private static String round(double v, int places) {
		return BigDecimal.valueOf(v).setScale(places, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
	}

	private static String percent(double v) {
		return BigDecimal.valueOf(v * 100).setScale(1, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() + "%";
	}
}

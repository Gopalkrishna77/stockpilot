package com.stockpilot.demo;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.stockpilot.catalog.DemoCatalog;
import com.stockpilot.identity.CurrentMember;
import com.stockpilot.identity.DemoAccounts;
import com.stockpilot.identity.OrganizationProfile;
import com.stockpilot.identity.Role;
import com.stockpilot.forecasting.ForecastService;
import com.stockpilot.importing.DemoSales;
import com.stockpilot.inventory.DemoInventory;
import com.stockpilot.purchasing.DemoPurchasing;
import com.stockpilot.purchasing.DemoPurchasing.DemoLine;
import com.stockpilot.warehouse.DemoWarehouses;

/**
 * Fills a new demo sandbox with Greenleaf Wholesale Foods, a fictional grocery wholesaler. Everything
 * goes through the normal services, so the audit log and reports are what real use would produce.
 *
 * <p>All names, addresses and products are made up. Email addresses use the reserved
 * {@code .example} domain, and barcodes start with 20, a range reserved for a business's own
 * internal codes, so none of them belongs to a real product.
 */
@Component
class DemoSeeder {

	static final String OWNER_NAME = "Demo Visitor";

	/** Category, unit, cost, supplier key, minimum order, order multiple. */
	private record Item(String sku, String name, String category, String unit, String cost, String supplier,
			String minOrder, String multiple) {
	}

	private record Vendor(String key, String name, String contact, String email, String phone, String city,
			String country, int leadTimeDays, String skuPrefix) {
	}

	static final List<String> CATEGORIES = List.of("Beverages", "Dairy & Eggs", "Bakery", "Pantry Staples",
			"Snacks & Confectionery", "Frozen Foods", "Household", "Personal Care");

	private static final List<Vendor> SUPPLIERS = List.of(
			new Vendor("riverbend", "Riverbend Beverage Co.", "Hannah Brooks", "orders@riverbend.example",
					"+1 555 0142 300", "Portland", "US", 5, "RB"),
			new Vendor("meadowfield", "Meadowfield Dairy", "Tom Walsh", "sales@meadowfield.example", "+1 555 0177 410",
					"Madison", "US", 2, "MF"),
			new Vendor("goldencrust", "Golden Crust Bakery Supply", "Elena Rossi", "trade@goldencrust.example",
					"+1 555 0119 520", "Columbus", "US", 2, "GC"),
			new Vendor("harvest", "Harvest Valley Foods", "Marcus Lee", "orders@harvestvalley.example",
					"+1 555 0163 630", "Sacramento", "US", 10, "HV"),
			new Vendor("crispworks", "Crispworks Snacks", "Aisha Bello", "hello@crispworks.example", "+1 555 0108 740",
					"Austin", "US", 7, "CW"),
			new Vendor("polarpeak", "Polar Peak Frozen", "Nils Berg", "orders@polarpeak.example", "+1 555 0151 850",
					"Minneapolis", "US", 6, "PP"),
			new Vendor("brighthome", "BrightHome Products", "Grace Kim", "b2b@brighthome.example", "+1 555 0126 960",
					"Atlanta", "US", 14, "BH"),
			new Vendor("clearwell", "Clearwell Personal Care", "Omar Haddad", "trade@clearwell.example",
					"+44 20 7946 0123", "Manchester", "GB", 12, "CL"),
			new Vendor("northgate", "Northgate Cash & Carry", "Ben Carter", "trade@northgate.example",
					"+1 555 0188 070", "Springfield", "US", 2, "NG"));

	static final List<Item> PRODUCTS = List.of(
			new Item("BEV-001", "Sparkling Water 12 × 500 ml", "Beverages", "CASE", "6.40", "riverbend", "10", "5"),
			new Item("BEV-002", "Still Spring Water 24 × 500 ml", "Beverages", "CASE", "7.20", "riverbend", "10", "5"),
			new Item("BEV-003", "Orange Juice 6 × 1 L", "Beverages", "CASE", "11.50", "riverbend", "10", "5"),
			new Item("BEV-004", "Apple Juice 6 × 1 L", "Beverages", "CASE", "10.80", "riverbend", "10", "5"),
			new Item("BEV-005", "Cola 24 × 330 ml", "Beverages", "CASE", "9.60", "riverbend", "10", "5"),
			new Item("BEV-006", "Lemon Iced Tea 12 × 500 ml", "Beverages", "CASE", "8.40", "riverbend", "10", "5"),
			new Item("BEV-007", "Ground Coffee 500 g", "Beverages", "EACH", "5.20", "harvest", "24", "12"),
			new Item("BEV-008", "Black Tea, 100 bags", "Beverages", "EACH", "2.90", "harvest", "24", "12"),
			new Item("BEV-009", "Oat Drink 6 × 1 L", "Beverages", "CASE", "9.90", "riverbend", "10", "5"),
			new Item("DAI-001", "Whole Milk 6 × 2 L", "Dairy & Eggs", "CASE", "8.10", "meadowfield", "20", "10"),
			new Item("DAI-002", "Semi-Skimmed Milk 6 × 2 L", "Dairy & Eggs", "CASE", "7.80", "meadowfield", "20", "10"),
			new Item("DAI-003", "Greek Yogurt 6 × 500 g", "Dairy & Eggs", "CASE", "9.00", "meadowfield", "10", "5"),
			new Item("DAI-004", "Salted Butter 20 × 250 g", "Dairy & Eggs", "CASE", "31.00", "meadowfield", "5", "1"),
			new Item("DAI-005", "Cheddar Cheese, block", "Dairy & Eggs", "KG", "7.40", "meadowfield", "10", "5"),
			new Item("DAI-006", "Free-Range Eggs, tray of 30", "Dairy & Eggs", "CASE", "6.90", "meadowfield", "20", "10"),
			new Item("DAI-007", "Mozzarella 12 × 125 g", "Dairy & Eggs", "CASE", "10.20", "meadowfield", "5", "1"),
			new Item("BAK-001", "White Sandwich Loaf", "Bakery", "EACH", "0.95", "goldencrust", "48", "12"),
			new Item("BAK-002", "Wholemeal Loaf", "Bakery", "EACH", "1.05", "goldencrust", "48", "12"),
			new Item("BAK-003", "Butter Croissants, pack of 6", "Bakery", "PACK", "2.40", "goldencrust", "24", "12"),
			new Item("BAK-004", "Plain Bagels, pack of 5", "Bakery", "PACK", "1.60", "goldencrust", "24", "12"),
			new Item("BAK-005", "Tortilla Wraps, pack of 8", "Bakery", "PACK", "1.30", "goldencrust", "24", "12"),
			new Item("BAK-006", "Burger Buns, pack of 6", "Bakery", "PACK", "1.10", "goldencrust", "24", "12"),
			new Item("PAN-001", "Long-Grain Rice, loose", "Pantry Staples", "KG", "1.20", "harvest", "100", "25"),
			new Item("PAN-002", "Basmati Rice 5 kg", "Pantry Staples", "BAG", "7.80", "harvest", "10", "5"),
			new Item("PAN-003", "Plain Flour, loose", "Pantry Staples", "KG", "0.62", "harvest", "100", "25"),
			new Item("PAN-004", "Spaghetti 20 × 500 g", "Pantry Staples", "CASE", "12.00", "harvest", "10", "5"),
			new Item("PAN-005", "Penne 20 × 500 g", "Pantry Staples", "CASE", "12.00", "harvest", "10", "5"),
			new Item("PAN-006", "Chopped Tomatoes 24 × 400 g", "Pantry Staples", "CASE", "10.60", "harvest", "10", "5"),
			new Item("PAN-007", "Extra Virgin Olive Oil 1 L", "Pantry Staples", "BOTTLE", "6.30", "harvest", "12", "6"),
			new Item("PAN-008", "Sunflower Oil 5 L", "Pantry Staples", "BOTTLE", "9.40", "harvest", "12", "6"),
			new Item("PAN-009", "Granulated Sugar, loose", "Pantry Staples", "KG", "0.85", "harvest", "100", "25"),
			new Item("PAN-010", "Rolled Oats 10 × 1 kg", "Pantry Staples", "CASE", "13.50", "harvest", "5", "1"),
			new Item("PAN-011", "Peanut Butter 12 × 340 g", "Pantry Staples", "CASE", "18.70", "harvest", "5", "1"),
			new Item("PAN-012", "Strawberry Jam 12 × 340 g", "Pantry Staples", "CASE", "15.30", "harvest", "5", "1"),
			new Item("PAN-013", "Red Lentils, loose", "Pantry Staples", "KG", "1.45", "harvest", "50", "25"),
			new Item("PAN-014", "Baked Beans 24 × 400 g", "Pantry Staples", "CASE", "11.20", "harvest", "10", "5"),
			new Item("SNK-001", "Sea Salt Crisps 12 × 150 g", "Snacks & Confectionery", "CASE", "10.80", "crispworks", "10", "5"),
			new Item("SNK-002", "Tortilla Chips 12 × 200 g", "Snacks & Confectionery", "CASE", "11.40", "crispworks", "10", "5"),
			new Item("SNK-003", "Milk Chocolate Bar 24 × 100 g", "Snacks & Confectionery", "CASE", "19.20", "crispworks", "5", "1"),
			new Item("SNK-004", "Digestive Biscuits 12 × 400 g", "Snacks & Confectionery", "CASE", "9.60", "crispworks", "10", "5"),
			new Item("SNK-005", "Mixed Nuts 12 × 200 g", "Snacks & Confectionery", "CASE", "21.60", "crispworks", "5", "1"),
			new Item("SNK-006", "Salted Popcorn 12 × 100 g", "Snacks & Confectionery", "CASE", "8.40", "crispworks", "10", "5"),
			new Item("SNK-007", "Fruit & Nut Bars, box of 24", "Snacks & Confectionery", "CASE", "16.80", "crispworks", "5", "1"),
			new Item("SNK-008", "Holiday Gingerbread Tin", "Snacks & Confectionery", "EACH", "4.50", "crispworks", "24", "12"),
			new Item("FRZ-001", "Vanilla Ice Cream 2 L", "Frozen Foods", "EACH", "3.10", "polarpeak", "24", "12"),
			new Item("FRZ-002", "Mixed Vegetables 10 × 1 kg", "Frozen Foods", "CASE", "12.50", "polarpeak", "5", "1"),
			new Item("FRZ-003", "Garden Peas 10 × 1 kg", "Frozen Foods", "CASE", "11.00", "polarpeak", "5", "1"),
			new Item("FRZ-004", "Margherita Pizza, case of 8", "Frozen Foods", "CASE", "14.40", "polarpeak", "5", "1"),
			new Item("FRZ-005", "Fish Fingers 8 × 20 pack", "Frozen Foods", "CASE", "19.60", "polarpeak", "5", "1"),
			new Item("FRZ-006", "Ice Lollies, box of 24", "Frozen Foods", "CASE", "9.80", "polarpeak", "10", "5"),
			new Item("HOU-001", "Washing-Up Liquid 12 × 900 ml", "Household", "CASE", "12.60", "brighthome", "5", "1"),
			new Item("HOU-002", "Laundry Detergent 2 L", "Household", "BOTTLE", "5.80", "brighthome", "12", "6"),
			new Item("HOU-003", "Paper Towels, pack of 6", "Household", "PACK", "4.20", "brighthome", "12", "6"),
			new Item("HOU-004", "Toilet Tissue, pack of 24", "Household", "PACK", "8.90", "brighthome", "12", "6"),
			new Item("HOU-005", "Bin Bags, roll of 50", "Household", "EACH", "2.10", "brighthome", "24", "12"),
			new Item("HOU-006", "All-Purpose Cleaner 12 × 750 ml", "Household", "CASE", "14.40", "brighthome", "5", "1"),
			new Item("HOU-007", "Aluminium Foil 30 m", "Household", "EACH", "1.90", "brighthome", "24", "12"),
			new Item("PER-001", "Hand Soap 12 × 300 ml", "Personal Care", "CASE", "13.20", "clearwell", "5", "1"),
			new Item("PER-002", "Shampoo 6 × 400 ml", "Personal Care", "CASE", "11.70", "clearwell", "5", "1"),
			new Item("PER-003", "Toothpaste 12 × 100 ml", "Personal Care", "CASE", "12.00", "clearwell", "5", "1"),
			new Item("PER-004", "Sunscreen SPF 30, 6 × 200 ml", "Personal Care", "CASE", "22.80", "clearwell", "5", "1"),
			new Item("PER-005", "Shower Gel 6 × 250 ml", "Personal Care", "CASE", "7.50", "clearwell", "5", "1"),
			new Item("PER-006", "Cotton Pads, pack of 100", "Personal Care", "PACK", "0.95", "clearwell", "24", "12"));

	/** A local wholesaler as a second source for a few items: dearer, but delivers in 2 days. */
	private static final Map<String, String> ALTERNATIVES = Map.of("PAN-001", "1.38", "PAN-003", "0.71", "PAN-009",
			"0.97", "BEV-007", "5.90", "DAI-006", "7.95");

	private final DemoAccounts accounts;
	private final DemoCatalog catalog;
	private final DemoWarehouses warehouses;
	private final DemoInventory inventory;
	private final DemoSales sales;
	private final ForecastService forecasts;
	private final DemoPurchasing purchasing;

	DemoSeeder(DemoAccounts accounts, DemoCatalog catalog, DemoWarehouses warehouses, DemoInventory inventory,
			DemoSales sales, ForecastService forecasts, DemoPurchasing purchasing) {
		this.forecasts = forecasts;
		this.purchasing = purchasing;
		this.accounts = accounts;
		this.catalog = catalog;
		this.warehouses = warehouses;
		this.inventory = inventory;
		this.sales = sales;
	}

	/** How each product sells, for the generated sales history. */
	static DemoSales.Pattern pattern(Item item) {
		String sku = item.sku();
		String season = switch (sku) {
			case "BEV-001", "BEV-002", "BEV-003", "BEV-004", "BEV-005", "BEV-006", "FRZ-001", "FRZ-006", "PER-004" -> "SUMMER";
			case "SNK-003", "SNK-005", "SNK-001", "SNK-002", "DAI-004", "BAK-003", "HOU-007" -> "HOLIDAY";
			case "SNK-008" -> "XMAS";
			case "PER-006", "PAN-013" -> "SPARSE";
			default -> "FLAT";
		};
		int base = switch (item.category()) {
			case "Beverages" -> 26;
			case "Dairy & Eggs" -> 34;
			case "Bakery" -> 55;
			case "Pantry Staples" -> 14;
			case "Snacks & Confectionery" -> 12;
			case "Frozen Foods" -> 10;
			case "Household" -> 9;
			default -> 7;
		};
		return new DemoSales.Pattern(sku, item.unit().equals("KG") ? base * 25 : base, season);
	}

	/** Creates and fills a sandbox in one transaction, and returns its owner. */
	@Transactional
	CurrentMember create(Duration lifetime) {
		DemoAccounts.Sandbox sandbox = accounts.create(
				new OrganizationProfile("Greenleaf Wholesale Foods", "Greenleaf Wholesale Foods LLC",
						"orders@greenleaf.example", "+1 555 0100 200", "https://greenleaf.example", null,
						"1200 Market Street", "Building C", "Springfield", null, "10001", "US", "USD", "UTC", "PO-"),
				OWNER_NAME,
				List.of(new DemoAccounts.Teammate("Maya Chen", Role.INVENTORY_MANAGER),
						new DemoAccounts.Teammate("Leo Martins", Role.WAREHOUSE_OPERATOR),
						new DemoAccounts.Teammate("Sara Okafor", Role.DEMAND_PLANNER),
						new DemoAccounts.Teammate("Daniel Novak", Role.PURCHASING),
						new DemoAccounts.Teammate("Priya Raman", Role.ANALYST)),
				lifetime);
		CurrentMember owner = sandbox.owner();
		CurrentMember manager = sandbox.teammates().get("Maya Chen");
		CurrentMember buyer = sandbox.teammates().get("Daniel Novak");

		// ---- Warehouses and bins, set up by the inventory manager ----
		UUID north = warehouses.warehouse(manager, "NORTH", "North Depot", "40 Harbor Road", "Springfield", "Northside", "10001",
				"US", "A-01 Dry goods, aisle A", "A-02 Dry goods, aisle A", "B-01 Drinks, aisle B",
				"B-02 Drinks, aisle B", "C-01 Household, aisle C", "COLD-1 Chiller", "FRZ-1 Freezer");
		UUID south = warehouses.warehouse(manager, "SOUTH", "South Depot", "915 Orchard Avenue", "Riverton", "Southside", "10077",
				"US", "A-01 Dry goods", "B-01 Drinks", "COLD-1 Chiller", "FRZ-1 Freezer");

		// ---- Categories and products ----
		Map<String, UUID> categories = new HashMap<>();
		for (String name : CATEGORIES) {
			categories.put(name, catalog.category(manager, name));
		}
		Map<String, UUID> products = new HashMap<>();
		int n = 0;
		for (Item item : PRODUCTS) {
			products.put(item.sku(), catalog.product(manager, item.sku(), item.name(), categories.get(item.category()),
					item.unit(), barcode(++n), new BigDecimal(item.cost())));
		}

		// ---- Suppliers and their terms, kept by the buyer ----
		Map<String, UUID> suppliers = new HashMap<>();
		Map<String, Vendor> vendors = new HashMap<>();
		for (Vendor v : SUPPLIERS) {
			suppliers.put(v.key(), catalog.supplier(buyer, v.name(), v.contact(), v.email(), v.phone(), v.city(),
					v.country(), v.leadTimeDays()));
			vendors.put(v.key(), v);
		}
		for (Item item : PRODUCTS) {
			Vendor v = vendors.get(item.supplier());
			catalog.terms(buyer, suppliers.get(v.key()), products.get(item.sku()),
					v.skuPrefix() + "-" + item.sku().replace("-", ""), new BigDecimal(item.cost()), null,
					new BigDecimal(item.minOrder()), new BigDecimal(item.multiple()), true);
		}
		for (var alternative : ALTERNATIVES.entrySet()) {
			Item item = PRODUCTS.stream().filter(i -> i.sku().equals(alternative.getKey())).findFirst().orElseThrow();
			catalog.terms(buyer, suppliers.get("northgate"), products.get(item.sku()), null,
					new BigDecimal(alternative.getValue()), null, BigDecimal.ONE, BigDecimal.ONE, false);
		}
		// ---- Opening stock, then a few days of warehouse activity ----
		CurrentMember operator = sandbox.teammates().get("Leo Martins");
		for (int i = 0; i < PRODUCTS.size(); i++) {
			Item item = PRODUCTS.get(i);
			UUID product = products.get(item.sku());
			BigDecimal cost = new BigDecimal(item.cost());
			int scale = item.unit().equals("KG") ? 20 : 1;
			inventory.receive(operator, product, north, String.valueOf((40 + (i * 37) % 160) * scale), cost,
					"Opening stock");
			// A few items are out of stock in the smaller depot, so the gaps show.
			if (i % 9 != 4) {
				inventory.receive(operator, product, south, String.valueOf((12 + (i * 23) % 70) * scale), cost,
						"Opening stock");
			}
		}
		UUID milk = products.get("DAI-001");
		UUID water = products.get("BEV-002");
		UUID coffee = products.get("BEV-007");
		UUID crisps = products.get("SNK-001");
		UUID order = inventory.reserve(operator, water, north, "30", "SO-2041 Corner Market");
		inventory.ship(operator, water, north, "18", order, "SO-2041 Corner Market");
		inventory.reserve(operator, crisps, north, "12", "SO-2042 Lakeside Cafe");
		inventory.ship(operator, milk, north, "25", null, "SO-2039 Hilltop Deli");
		inventory.ship(operator, coffee, south, "10", null, "SO-2040 Station Kiosk");
		inventory.transfer(operator, water, north, south, "40", "TR-0007");
		inventory.adjust(manager, milk, north, "-3", "DAMAGED", "Crushed crate found at unloading.");
		UUID wrong = inventory.receive(operator, products.get("BAK-003"), north, "48", new BigDecimal("2.40"),
				"GC-8812");
		inventory.reverse(manager, wrong, "Delivery note was for the South Depot. Booked there instead.");
		inventory.receive(operator, products.get("BAK-003"), south, "48", new BigDecimal("2.40"), "GC-8812");

		// ---- Purchase orders at every stage: drafted by the buyer, approved by the inventory manager ----
		var price = (java.util.function.Function<String, BigDecimal>) sku -> new BigDecimal(
				PRODUCTS.stream().filter(i -> i.sku().equals(sku)).findFirst().orElseThrow().cost());
		var line = (java.util.function.BiFunction<String, String, DemoLine>) (sku, quantity) -> new DemoLine(
				products.get(sku), quantity, price.apply(sku));
		// Delivered in full, a day later than the dairy's usual 2 days.
		UUID dairy = purchasing.draft(buyer, suppliers.get("meadowfield"), north, null,
				List.of(line.apply("DAI-001", "40"), line.apply("DAI-005", "200"), line.apply("DAI-003", "20")));
		purchasing.approve(manager, dairy);
		purchasing.send(buyer, dairy, "Email to Tom Walsh", 3);
		purchasing.receive(operator, dairy, "MF-30418", Map.of(milk, "40", products.get("DAI-005"), "200",
				products.get("DAI-003"), "20"));
		// Delivered in full, on time.
		UUID bakery = purchasing.draft(buyer, suppliers.get("goldencrust"), south, null,
				List.of(line.apply("BAK-001", "96"), line.apply("BAK-004", "48")));
		purchasing.approve(manager, bakery);
		purchasing.send(buyer, bakery, "Supplier portal", 2);
		purchasing.receive(operator, bakery, "GC-8840", Map.of(products.get("BAK-001"), "96", products.get("BAK-004"), "48"));
		// Part of it has arrived; the rest is still due.
		UUID drinks = purchasing.draft(buyer, suppliers.get("riverbend"), south, "Summer stock-up.",
				List.of(line.apply("BEV-001", "30"), line.apply("BEV-005", "40"), line.apply("BEV-002", "50")));
		purchasing.approve(manager, drinks);
		purchasing.send(buyer, drinks, "Email to Hannah Brooks", 4);
		purchasing.receive(operator, drinks, "RB-55120", Map.of(products.get("BEV-001"), "30", products.get("BEV-005"), "20"));
		// Sent 13 days ago with a 10-day lead time, and nothing has come: late.
		UUID pantry = purchasing.draft(buyer, suppliers.get("harvest"), south, null,
				List.of(line.apply("PAN-001", "500"), line.apply("PAN-010", "20"), line.apply("PAN-013", "100")));
		purchasing.approve(manager, pantry);
		purchasing.send(buyer, pantry, "Phone call with Marcus Lee", 13);
		// On its way.
		UUID snacks = purchasing.draft(buyer, suppliers.get("crispworks"), north, null,
				List.of(line.apply("SNK-001", "30"), line.apply("SNK-004", "20")));
		purchasing.approve(manager, snacks);
		purchasing.send(buyer, snacks, "Email to Aisha Bello", 1);
		// Approved, not sent yet.
		UUID frozen = purchasing.draft(buyer, suppliers.get("polarpeak"), south, "Ice lollies ahead of the heat wave.",
				List.of(line.apply("FRZ-006", "20"), line.apply("FRZ-001", "48")));
		purchasing.approve(manager, frozen);
		// Waiting for approval: the visitor, as the owner, can approve it.
		purchasing.draft(buyer, suppliers.get("clearwell"), north, null,
				List.of(line.apply("PER-001", "10"), line.apply("PER-003", "10")));

		// ---- Two and a half years of weekly sales history, imported by the demand planner ----
		sales.generate(sandbox.teammates().get("Sara Okafor"), PRODUCTS.stream().map(DemoSeeder::pattern).toList());
		// The first forecast runs in the background once the sandbox is saved.
		forecasts.startForDemo(sandbox.teammates().get("Sara Okafor"));
		return owner;
	}

	/** A 13-digit barcode in the 20 prefix range, with a correct check digit. */
	static String barcode(int n) {
		String body = "20" + String.format("%010d", 4200000L + n);
		int sum = 0;
		for (int i = 0; i < 12; i++) {
			sum += (body.charAt(i) - '0') * (i % 2 == 0 ? 1 : 3);
		}
		return body + (10 - sum % 10) % 10;
	}
}

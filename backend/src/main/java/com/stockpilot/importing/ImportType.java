package com.stockpilot.importing;

import java.util.List;

import com.stockpilot.identity.Permission;

/** What can be imported, the fields each needs, and the column names that suggest each field. */
enum ImportType {

	PRODUCTS(Permission.EDIT_CATALOG, List.of(
			new Field("sku", "SKU", true, List.of("sku", "itemcode", "productcode", "code", "item", "articlenumber")),
			new Field("name", "Name", true, List.of("name", "productname", "itemname", "title")),
			new Field("unit", "Unit", true, List.of("unit", "uom", "unitofmeasure", "units")),
			new Field("category", "Category", false, List.of("category", "group", "productgroup", "department")),
			new Field("barcode", "Barcode", false, List.of("barcode", "ean", "upc", "gtin", "ean13")),
			new Field("unitCost", "Standard cost", false, List.of("unitcost", "cost", "costprice", "standardcost")),
			new Field("description", "Description", false, List.of("description", "notes", "details"))),
			List.of("sku,name,unit,category,barcode,unit_cost,description",
					"BEV-101,Sparkling Water 12 x 500 ml,CASE,Beverages,,6.40,",
					"PAN-101,Long-Grain Rice (loose),KG,Pantry Staples,,1.20,Sold by weight")),

	OPENING_STOCK(Permission.ADJUST_STOCK, List.of(
			new Field("sku", "SKU", true, List.of("sku", "itemcode", "productcode", "code", "item")),
			new Field("warehouse", "Warehouse code", true, List.of("warehouse", "warehousecode", "depot", "site", "store")),
			new Field("quantity", "Quantity", true, List.of("quantity", "qty", "onhand", "stock", "count")),
			new Field("unitCost", "Cost per unit", false, List.of("unitcost", "cost", "costprice", "averagecost")),
			new Field("location", "Bin", false, List.of("bin", "location", "binlocation", "shelf"))),
			List.of("sku,warehouse,quantity,unit_cost,bin", "BEV-101,NORTH,120,6.40,B-01", "PAN-101,NORTH,850.5,1.20,")),

	SALES(null, List.of(
			new Field("date", "Date", true, List.of("date", "saledate", "solddate", "orderdate", "day", "invoicedate", "week", "weekstarting", "weekof", "period")),
			new Field("sku", "SKU", true, List.of("sku", "itemcode", "productcode", "code", "item")),
			new Field("warehouse", "Warehouse code", true, List.of("warehouse", "warehousecode", "depot", "site", "store")),
			new Field("quantity", "Quantity sold", true, List.of("quantity", "qty", "sold", "unitssold", "quantitysold", "qtysold", "units", "volume")),
			new Field("returned", "Quantity returned", false, List.of("returned", "returns", "returnqty", "quantityreturned")),
			new Field("channel", "Channel", false, List.of("channel", "saleschannel", "customertype")),
			new Field("reference", "Order or invoice number", false,
					List.of("reference", "ref", "orderref", "orderid", "ordernumber", "orderno", "invoice", "invoicenumber", "invoiceno", "invoiceref", "externalref"))),
			List.of("date,sku,warehouse,quantity,returned,channel,reference", "2026-11-02,BEV-101,NORTH,24,0,Wholesale,INV-55120",
					"2026-11-02,PAN-101,SOUTH,40.25,0,Retail,INV-55121"));

	record Field(String name, String label, boolean required, List<String> aliases) {
	}

	/** Besides RUN_IMPORTS, what the person must be allowed to do with the records an import creates. */
	private final Permission alsoNeeds;

	private final List<Field> fields;

	private final List<String> template;

	ImportType(Permission alsoNeeds, List<Field> fields, List<String> template) {
		this.alsoNeeds = alsoNeeds;
		this.fields = fields;
		this.template = template;
	}

	Permission alsoNeeds() {
		return alsoNeeds;
	}

	List<Field> fields() {
		return fields;
	}

	String template() {
		return String.join("\r\n", template) + "\r\n";
	}

	static String normalize(String header) {
		return header.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]", "");
	}
}

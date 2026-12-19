export const IMPORT_TYPES = {
  PRODUCTS: {
    label: 'Products',
    description: 'Add many products at once: SKU, name, unit, and optionally category, barcode and cost.',
    permission: 'EDIT_CATALOG',
  },
  OPENING_STOCK: {
    label: 'Opening stock',
    description: 'Set starting quantities per product and warehouse. Each row becomes a receipt in the ledger.',
    permission: 'ADJUST_STOCK',
  },
  SALES: {
    label: 'Sales history',
    description: 'Past sales by date, product and warehouse. Used for forecasting; it does not move stock.',
    permission: null,
  },
}

export const STATUSES = {
  UPLOADED: { label: 'Not checked yet', tone: 'wait' },
  VALIDATED: { label: 'Checked, not saved', tone: 'wait' },
  COMMITTED: { label: 'Imported', tone: 'good' },
  UNDONE: { label: 'Undone', tone: 'neutral' },
}

export const DATE_FORMATS = [
  ['ISO', 'Year-month-day (2026-12-31)'],
  ['DMY', 'Day/month/year (31/12/2026)'],
  ['MDY', 'Month/day/year (12/31/2026)'],
]

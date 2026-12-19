export const STATUSES = {
  DRAFT: { label: 'Draft', tone: 'neutral' },
  APPROVED: { label: 'Approved', tone: 'neutral' },
  SENT: { label: 'Sent', tone: 'wait' },
  PARTLY_RECEIVED: { label: 'Partly received', tone: 'wait' },
  RECEIVED: { label: 'Received', tone: 'good' },
  CLOSED: { label: 'Closed short', tone: 'neutral' },
  CANCELLED: { label: 'Cancelled', tone: 'neutral' },
}

export const FILTERS = [
  ['OPEN', 'Open'],
  ['DRAFT', 'To approve'],
  ['APPROVED', 'To send'],
  ['AWAITING', 'Awaiting delivery'],
  ['LATE', 'Late'],
  ['DONE', 'Finished'],
  ['ALL', 'All'],
]

/** Up to this share more than ordered can be received, as on the server. */
export const OVER_RECEIPT_ALLOWANCE = 1.1

export function days(n) {
  return n === 1 ? '1 day' : `${n} days`
}

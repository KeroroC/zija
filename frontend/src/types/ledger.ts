export type Book = "PERSONAL" | "SHARED";
export type EntryType = "EXPENSE" | "INCOME" | "REFUND";
export interface Draft {
  type: EntryType;
  amount: number;
  date: string;
  description: string;
  category: string;
  merchant?: string;
  payment?: string;
  note?: string;
  tags?: string;
  receipt?: string | null;
  refundOf?: string;
}

export interface Entry extends Draft {
  id: string;
  version: number;
  batchId: string;
  displayName: string;
  accountId: string;
  editable: boolean;
  deleted: boolean;
  hasReceipt: boolean;
}

export interface Revision {
  action: string;
  at: string;
  actor: string;
  snapshot: Entry;
}

export interface Period {
  from: string;
  to: string;
}

export interface Stats {
  income: number;
  expense: number;
  balance: number;
  count: number;
  previousExpense: number;
  yearAgoExpense: number;
  byCategory: Record<string, number>;
  byMember: Record<string, number>;
  trend: Record<string, { income: number; expense: number }>;
}

export interface LedgerState {
  book: Book;
  defaultBook: Book;
  today: string;
  accountId: string;
  owner: boolean;
  categories: string[];
  rules: Record<string, string>;
  entries: Entry[];
  stats: Stats;
}

export interface Settings {
  defaultBook?: Book;
  category?: string;
  description?: string;
  correction?: string;
}

export interface QueryResult extends Period {
  queriedAt?: string;
  book: Book;
  answer: string;
  category?: string;
  keyword?: string;
  stats: Stats;
}

export interface Parsed {
  book: Book;
  items: Draft[];
  question?: string;
  query?: QueryResult;
}

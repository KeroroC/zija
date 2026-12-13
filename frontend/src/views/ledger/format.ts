import type { Draft, Entry, Period, QueryResult } from "../../types/ledger";

// Keep the financial answer out of browser history.
let pending: { query: QueryResult; trend: boolean } | undefined;
export function linkLookup(query: QueryResult, trend: boolean) { pending = { query, trend }; }
export function takeLookup() {
  const link = pending;
  pending = undefined;
  return link;
}
export const books = { PERSONAL: "个人账本", SHARED: "家庭共享账本" };
export const types = { EXPENSE: "支出", INCOME: "收入", REFUND: "退款" };

const yuan = new Intl.NumberFormat("zh-CN", { style: "currency", currency: "CNY" });
export const money = (value: number) => yuan.format(value);

export function entryKey(): string {
  if (typeof crypto.randomUUID === "function") return crypto.randomUUID();
  // Local HTTP deployments can use getRandomValues even outside secure contexts.
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  bytes[6] = (bytes[6] & 0x0f) | 0x40;
  bytes[8] = (bytes[8] & 0x3f) | 0x80;
  return Array.from(bytes, (b, i) => ([4, 6, 8, 10].includes(i) ? "-" : "") +
    b.toString(16).padStart(2, "0")).join("");
}

export function monthPeriod(month: string): Period {
  const [year, number] = month.split("-").map(Number);
  const last = new Date(Date.UTC(year, number, 0)).getUTCDate();
  return { from: month + "-01", to: month + "-" + last };
}

export function expense(items: Draft[]) {
  return items.reduce((sum, item) => sum + Math.round(item.amount * 100)
    * (item.type === "EXPENSE" ? 1 : item.type === "REFUND" ? -1 : 0), 0) / 100;
}

export function matches(entry: Entry, category: string, keyword: string) {
  return (!category || entry.category === category || entry.category.startsWith(category + "/"))
    && (!keyword || [entry.description, entry.payment, entry.merchant, entry.tags, entry.note, entry.category, entry.displayName]
      .some(value => value?.toLowerCase().includes(keyword.toLowerCase())));
}

export function readData(file: Blob) {
  return new Promise<string>((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result));
    reader.onerror = () => reject(new Error("文件读取失败"));
    reader.readAsDataURL(file);
  });
}

import { getJson, postJson, postJsonWithIdempotency, putJson } from "./http";
import type { Book, Draft, Entry, LedgerState, Parsed, Period, QueryResult, Revision, Settings } from "../types/ledger";

const base = "/api/v1/ledger";

export function fetchLedger(book?: Book, period?: Period) {
  const params = new URLSearchParams({ ...period });
  if (book) params.set("book", book);
  return getJson<LedgerState>(base + "/state" + (params.size ? "?" + params : ""));
}

export function createEntries(book: Book, items: Draft[], confirmDuplicate: boolean, key: string) {
  return postJsonWithIdempotency<Entry[]>(base + "/entries", { book, items, confirmDuplicate }, key);
}

export function fetchEntry(id: string) {
  return getJson<Entry>(base + "/entries/" + id);
}

export function updateEntry({ id, version }: Entry, draft: Draft) {
  return putJson(base + "/entries/" + id, { ...draft, version });
}

export function toggleDeleted({ id, version, deleted }: Entry) {
  return postJson(base + "/entries/" + id + (deleted ? "/restore" : "/delete"), { version });
}

export function undoBatch(batchId: string) {
  return postJson(base + "/batches/" + batchId + "/undo", {});
}

export function fetchHistory(id: string) {
  return getJson<Revision[]>(base + "/entries/" + id + "/history");
}

export function saveSettings(book: Book, settings: Settings) {
  return postJson(base + "/settings", { book, ...settings });
}

export function parseEntries(book: Book, text: string) {
  return postJson<Parsed>(base + "/parse", { book, text });
}

export function askLedger(book: Book, text: string) {
  return postJson<QueryResult>(base + "/ask", { book, text });
}

export function transcribe(audio: string) {
  return postJson<{ text: string }>(base + "/transcribe", { audio });
}

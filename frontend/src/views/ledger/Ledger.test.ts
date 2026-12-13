import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { flushPromises, mount } from "@vue/test-utils";
import { createMemoryHistory, createRouter } from "vue-router";
import ElementPlus from "element-plus";
import * as api from "../../api/ledger";
import { ApiError } from "../../api/http";
import type { Entry, LedgerState } from "../../types/ledger";
import LedgerPage from "./LedgerPage.vue";
import LedgerAsk from "./LedgerAsk.vue";
import LedgerVoice from "./LedgerVoice.vue";
import { entryKey, expense, monthPeriod } from "./format";

vi.mock("../../api/ledger");

const entry: Entry = {
  type: "EXPENSE", description: "早餐", category: "饮食", amount: 8, date: "2026-12-13",
  accountId: "me", displayName: "成员", id: "one", batchId: "batch", editable: true, deleted: false,
  hasReceipt: false, version: 1
};
const state: LedgerState = {
  book: "PERSONAL", defaultBook: "PERSONAL", today: entry.date, accountId: "me", owner: false,
  categories: ["饮食", "交通"], entries: [entry], rules: {},
  stats: { income: 0, expense: 8, balance: -8, count: 1, previousExpense: 12, yearAgoExpense: 8,
    byCategory: { 饮食: 8 }, byMember: {}, trend: { [entry.date]: { income: 0, expense: 8 } } }
};

function options() {
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: "/", component: LedgerPage }] });
  return { global: { plugins: [router, ElementPlus], stubs: { teleport: true, transition: false } } };
}

async function page() {
  const wrapper = mount(LedgerPage, options());
  await flushPromises();
  return wrapper;
}
async function send(wrapper: Awaited<ReturnType<typeof page>>, text: string) {
  await wrapper.get('[aria-label="一句话记账"]').setValue(text);
  await wrapper.get(".composer form.row").trigger("submit");
  await flushPromises();
}

beforeEach(() => {
  vi.resetAllMocks();
  vi.mocked(api.fetchLedger).mockResolvedValue(state);
  vi.mocked(api.parseEntries).mockResolvedValue({ book: "PERSONAL", items: [entry] });
  vi.mocked(api.createEntries).mockResolvedValue([entry]);
});
afterEach(() => { vi.unstubAllGlobals(); });

describe("家庭账本", () => {
  it("局域网 HTTP 也能生成 UUID 幂等键", () => {
    vi.stubGlobal("crypto", { getRandomValues: crypto.getRandomValues.bind(crypto) });
    expect(entryKey()).toMatch(/^[\da-f]{8}-[\da-f]{4}-4[\da-f]{3}-[89ab][\da-f]{3}-[\da-f]{12}$/);
  });

  it("按自然月选择范围，退款冲减支出，收入不冲减", () => {
    expect(monthPeriod("2024-02").to).toBe("2024-02-29");
    expect(expense([entry, { ...entry, type: "INCOME" }, { ...entry, type: "REFUND", amount: 1.1 }])).toBe(6.9);
  });

  it("清晰的多笔输入一次保存并可整组撤销", async () => {
    const items = [entry, { ...entry, id: "two", description: "打车", amount: 20 }];
    vi.mocked(api.parseEntries).mockResolvedValue({ book: "PERSONAL", items });
    vi.mocked(api.createEntries).mockResolvedValue(items);
    const wrapper = await page();
    await send(wrapper, "早餐8打车20");
    expect(api.createEntries).toHaveBeenCalledExactlyOnceWith("PERSONAL", items, false, expect.any(String));
    expect(wrapper.text()).toContain("已记 2 笔");
    await wrapper.get(".composer [role=status] button").trigger("click");
    expect(api.undoBatch).toHaveBeenCalledWith("batch");
    wrapper.unmount();
  });

  it("待补充的整组预览不能单独提交已识别的部分", async () => {
    vi.mocked(api.parseEntries).mockResolvedValueOnce({ book: "PERSONAL", items: [entry], question: "午饭多少钱？" });
    const wrapper = await page();
    await send(wrapper, "早饭8，午饭忘了");
    await wrapper.findAll(".composer button").find(b => b.text() === "预览整组")!.trigger("click");
    await flushPromises();
    wrapper.get(".drafts").element.closest("form")!.dispatchEvent(new Event("submit"));
    expect(api.createEntries).not.toHaveBeenCalled();
    wrapper.unmount();
  });

  it("歧义追问后仍需整组确认", async () => {
    vi.mocked(api.parseEntries).mockResolvedValueOnce({ book: "PERSONAL", items: [], question: "早餐多少钱？" });
    const wrapper = await page();
    await send(wrapper, "早餐");
    expect(wrapper.text()).toContain("早餐多少钱？");
    await send(wrapper, "8");
    expect(api.parseEntries).toHaveBeenLastCalledWith("PERSONAL", "早餐，补充：8");
    expect(api.createEntries).not.toHaveBeenCalled();
    await wrapper.get(".drafts").element.closest("form")?.dispatchEvent(new Event("submit"));
    expect(api.createEntries).toHaveBeenCalledTimes(1);
    wrapper.unmount();
  });

  it("重复提示后仅显式确认才继续，网络错误重试复用幂等键", async () => {
    vi.mocked(api.createEntries)
      .mockRejectedValueOnce(new ApiError("重复", "ledger_duplicate", 409))
      .mockRejectedValueOnce(new Error("断网"));
    const wrapper = await page();
    await send(wrapper, "早餐8");
    expect(wrapper.text()).toContain("仍然入账");
    expect(api.createEntries).toHaveBeenCalledTimes(1);
    const form = wrapper.get(".drafts").element.closest("form")!;
    form.dispatchEvent(new Event("submit"));
    await flushPromises();
    form.dispatchEvent(new Event("submit"));
    await flushPromises();
    const calls = vi.mocked(api.createEntries).mock.calls;
    expect(calls[1][2]).toBe(true);
    expect(calls[2][3]).toEqual(calls[1][3]);
    wrapper.unmount();
  });

  it("共享账本其他成员的账目仅显示历史", async () => {
    vi.mocked(api.fetchLedger).mockResolvedValue({ ...state, book: "SHARED", entries: [{ ...entry, editable: false }] });
    const wrapper = await page();
    expect(wrapper.get("article").text()).toContain("历史");
    expect(wrapper.get("article").text()).not.toMatch(/修改|删除|退款/);
    wrapper.unmount();
  });

  it("家庭问答只走查账接口", async () => {
    const wrapper = mount(LedgerAsk, options());
    vi.mocked(api.askLedger).mockResolvedValue({ book: "SHARED", ...monthPeriod("2026-12"), answer: "支出8元", stats: state.stats });
    await wrapper.get("select").setValue("SHARED");
    await wrapper.get("input").setValue("早餐多少钱？");
    await wrapper.get("form").trigger("submit");
    await flushPromises();
    expect(api.askLedger).toHaveBeenCalledWith("SHARED", "早餐多少钱？");
    expect(wrapper.text()).toContain("查看趋势");
    expect(api.parseEntries).not.toHaveBeenCalled();
    expect(api.createEntries).not.toHaveBeenCalled();
    wrapper.unmount();
  });

  it("上滑取消不发送语音，释放麦克风", async () => {
    const stop = vi.fn();
    const stream = { getTracks: () => [{ stop }] };
    vi.stubGlobal("navigator", { mediaDevices: { getUserMedia: vi.fn().mockResolvedValue(stream) } });
    vi.stubGlobal("MediaRecorder", class {
      stream = stream;
      state = "recording";
      start = vi.fn();
      stop = vi.fn();
    });
    const wrapper = mount(LedgerVoice, { ...options(), props: { disabled: false } });
    const button = wrapper.get("button");
    button.element.setPointerCapture = vi.fn();
    await button.trigger("pointerdown", { button: 0, pointerId: 1, isPrimary: true, clientY: 200 });
    await flushPromises();
    await button.trigger("pointermove", { pointerId: 1, clientY: 100 });
    expect(button.text()).toContain("松开取消");
    await button.trigger("pointerup", { pointerId: 1, clientY: 100 });
    expect(stop).toHaveBeenCalledOnce();
    expect(api.transcribe).not.toHaveBeenCalled();
    wrapper.unmount();
  });
});

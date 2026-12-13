<template>
  <div class="ledger page-container">
    <div class="scroll" ref="scroll">
      <header class="page-header">
        <h1 class="page-title">记账</h1>
        <select v-if="state" aria-label="当前账本" :value="state.book" :disabled="busy"
          @change="switchBook(($event.target as HTMLSelectElement).value as Book)">
          <option v-for="(name, book) in books" :key="book" :value="book">{{ name }}</option>
        </select>
        <el-button :disabled="busy || !state" @click="ask = true" :icon="ChatDotRound">查账</el-button>
      </header>
      <div v-if="error" role="alert">{{ error }} <el-button @click="load(state?.book, period)">重试</el-button></div>
      <el-skeleton v-if="!state && loading" animated />
      <template v-if="state">
        <div class="row period">
          <input aria-label="选择月份" type="month" :value="period?.from.slice(0, 7)" :disabled="busy"
            @change="selectMonth(($event.target as HTMLInputElement).value)" />
          <el-button link :disabled="busy" @click="range({ from: state.today, to: state.today })">今日</el-button>
          <el-button link :disabled="busy" @click="selectMonth(state.today.slice(0, 7))">本月</el-button>
          <el-button link :disabled="busy" @click="year">本年</el-button>
          <el-button link :disabled="busy" @click="custom = !custom">自定义</el-button>
        </div>
        <form class="row" v-if="custom" @submit.prevent="range({ from, to })">
          <input type="date" v-model="from" required aria-label="开始日期" />
          <input type="date" v-model="to" required :min="from" aria-label="结束日期" />
          <el-button native-type="submit" :disabled="busy">应用</el-button>
        </form>
        <p v-if="period" class="muted">{{ period.from }} 至 {{ period.to }} · {{ stats.count }} 笔
          <template v-if="lookup">
            · {{ lookup.category }} {{ lookup.keyword }}
            <el-button link @click="reset">清除查询</el-button>
          </template>
        </p>
        <div class="totals">
          <div v-for="(n, label) in { 支出: stats.expense, 收入: stats.income, 结余: stats.balance }" :key="label">
            {{ label }}<strong>{{ money(n) }}</strong>
          </div>
        </div>
        <el-tabs v-model="tab">
          <el-tab-pane v-for="name in ['明细', '统计', '设置']" :key="name" :name="name" :label="name" :disabled="busy" />
        </el-tabs>
        <section v-if="tab === '明细'">
          <div class="row filters">
            <el-input v-model.trim="keyword" placeholder="搜索摘要、商家、标签…" clearable aria-label="搜索账目" />
            <select v-model="category" aria-label="筛选分类">
              <option value="">全部分类</option>
              <option v-for="c in state.categories" :key="c">{{ c }}</option>
            </select>
            <select v-model="type" aria-label="筛选类型">
              <option value="">全部类型</option>
              <option v-for="(name, key) in types" :key="key" :value="key">{{ name }}</option>
            </select>
            <select v-if="state.book === 'SHARED'" v-model="member" aria-label="筛选成员">
              <option value="">全部成员</option>
              <option v-for="name in members" :key="name">{{ name }}</option>
            </select>
            <el-checkbox v-model="deleted">已删除</el-checkbox>
            <el-button link @click="reset">重置</el-button>
          </div>
          <el-empty v-if="!groups.length" description="暂无账目" />
          <section v-for="[day, rows] in groups" :key="day">
            <h2>{{ day }} <span class="muted">{{ deleted ? "已删除" : '支出 ' + money(expense(rows)) }}</span></h2>
            <article v-for="entry in rows" :key="entry.id">
              <div>
                <strong>{{ entry.description }}</strong>
                <div class="muted">
                  {{ entry.category }} · {{ entry.displayName }}
                  {{ [entry.merchant, entry.payment, entry.tags, entry.note].filter(Boolean).join(" · ") }}
                  {{ entry.refundOf ? " · 关联退款" : "" }}
                </div>
              </div>
              <b :class="{ positive: entry.type !== 'EXPENSE' }">{{ types[entry.type] }} {{ money(entry.amount) }}</b>
              <div class="row buttons">
                <el-button v-if="entry.hasReceipt" link :disabled="busy" @click="receipt(entry)">凭证</el-button>
                <el-button link :disabled="busy" @click="history(entry)">历史</el-button>
                <template v-if="entry.editable">
                  <template v-if="!entry.deleted">
                    <el-button v-if="entry.type === 'EXPENSE'" link :disabled="busy" @click="composer?.manual(entry)">退款</el-button>
                    <el-button link type="primary" :disabled="busy" @click="composer?.edit(entry)">修改</el-button>
                  </template>
                  <el-button link :disabled="busy" @click="toggle(entry)">{{ entry.deleted ? "恢复" : "删除" }}</el-button>
                </template>
              </div>
            </article>
          </section>
        </section>
        <LedgerStats v-else-if="tab === '统计'" :stats="stats" :shared="state.book === 'SHARED'" :entries="active" @details="details" />
        <LedgerSettings v-else :state="state" :key="state.book" @refresh="refresh" />
        <el-dialog v-model="ask" title="查账" width="min(94%, var(--zj-width-ai-form))" destroy-on-close>
          <LedgerAsk v-if="ask" :book="state.book" @show="show" />
        </el-dialog>
        <el-dialog v-model="viewer" width="min(94%, var(--zj-width-ai-form))" :title="image ? '凭证' : '历史版本'">
          <img v-if="image" :src="image" alt="凭证" />
          <section v-for="rev in revisions" :key="rev.snapshot.version">
            <h2>{{ actions[rev.action] ?? rev.action }} · {{ rev.actor }}</h2>
            <p>{{ new Date(rev.at).toLocaleString('zh-CN') }} · 版本 {{ rev.snapshot.version }}</p>
            <p>{{ rev.snapshot.date }} · {{ rev.snapshot.description }} · {{ rev.snapshot.category }}
              {{ types[rev.snapshot.type] }} {{ money(rev.snapshot.amount) }}</p>
            <p>{{ [rev.snapshot.merchant, rev.snapshot.payment, rev.snapshot.tags, rev.snapshot.note].filter(Boolean).join(" · ") }}</p>
          </section>
        </el-dialog>
      </template>
    </div>
    <LedgerComposer v-if="state" v-show="tab === '明细'" ref="composer" :state="state"
      @refresh="refresh" @lock="locked = $event" @show="show" />
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import { ChatDotRound } from "@element-plus/icons-vue";
import { ElMessage, ElMessageBox } from "element-plus";
import { fetchEntry, fetchHistory, fetchLedger, toggleDeleted } from "../../api/ledger";
import type { Book, Entry, LedgerState, Period, QueryResult, Revision } from "../../types/ledger";
import { books, expense, matches, money, monthPeriod, takeLookup, types } from "./format";
import LedgerComposer from "./LedgerComposer.vue";
import LedgerStats from "./LedgerStats.vue";
import LedgerSettings from "./LedgerSettings.vue";
import LedgerAsk from "./LedgerAsk.vue";

const route = useRoute();
const router = useRouter();
const state = ref<LedgerState>();
const composer = ref<InstanceType<typeof LedgerComposer>>();
const scroll = ref<HTMLElement>();
const period = ref<Period>();
const from = ref("");
const to = ref("");
const custom = ref(false);
const tab = ref("明细");
const loading = ref(false);
const locked = ref(false);
const busy = computed(() => loading.value || locked.value);
const error = ref("");
const keyword = ref("");
const category = ref("");
const type = ref("");
const member = ref("");
const deleted = ref(false);
const ask = ref(false);
const viewer = ref(false);
const lookup = ref<QueryResult>();
const image = ref("");
const revisions = ref<Revision[]>([]);
const actions: Record<string, string> = { CREATE: "创建", UPDATE: "修改", EDIT: "修改", DELETE: "删除", RESTORE: "恢复", UNDO: "撤销" };
const stats = computed(() => lookup.value?.stats ?? state.value!.stats);
const members = computed(() => new Set(state.value?.entries.map(e => e.displayName)));
const scoped = computed(() => {
  const query = lookup.value;
  return (state.value?.entries ?? []).filter(e => !query ||
    (matches(e, query.category || "", "") && (!query.keyword ||
      [e.description, e.merchant, e.tags, e.note].some(value => value?.includes(query.keyword!)))));
});
const active = computed(() => scoped.value.filter(e => !e.deleted));
const groups = computed(() => {
  const days = new Map<string, Entry[]>();
  for (const entry of scoped.value) {
    if (entry.deleted !== deleted.value || !matches(entry, category.value, keyword.value)
      || (member.value && entry.displayName !== member.value) || (type.value && type.value !== entry.type)) continue;
    const rows = days.get(entry.date) ?? [];
    rows.push(entry);
    days.set(entry.date, rows);
  }
  return [...days].sort(([a], [b]) => b.localeCompare(a));
});

function reset() {
  lookup.value = undefined;
  keyword.value = category.value = member.value = type.value = "";
  deleted.value = false;
}

let sequence = 0;
async function load(book?: Book, dates?: Period, query?: QueryResult) {
  const current = ++sequence;
  loading.value = true;
  error.value = "";
  try {
    const next = await fetchLedger(book, dates);
    if (current !== sequence) return;
    if (next.book !== state.value?.book || query || lookup.value) reset();
    state.value = next;
    lookup.value = query;
    period.value = dates ?? monthPeriod(next.today.slice(0, 7));
    from.value = period.value.from;
    to.value = period.value.to;
    custom.value = false;
  } catch (e) {
    error.value = e instanceof Error ? e.message : "账本加载失败";
  } finally {
    if (current === sequence) loading.value = false;
  }
}

function switchBook(book: Book) {
  composer.value?.clear();
  load(book, period.value);
}
function range(dates: Period) { load(state.value?.book, dates); }
function selectMonth(month: string) { if (month) range(monthPeriod(month)); }
function year() {
  const value = state.value!.today.slice(0, 4);
  range({ from: value + "-01-01", to: value + "-12-31" });
}
function refresh(book: Book, date?: string) {
  if (date) reset();
  const outside = date && period.value && (date < period.value.from || date > period.value.to);
  load(book, outside ? monthPeriod(date.slice(0, 7)) : period.value);
}

function details(label: string, isMember: boolean) {
  keyword.value = type.value = "";
  deleted.value = false;
  member.value = isMember ? label : "";
  category.value = isMember ? "" : label;
  tab.value = "明细";
}
async function show(query: QueryResult, trend: boolean) {
  ask.value = false;
  tab.value = trend ? "统计" : "明细";
  await load(query.book, { from: query.from, to: query.to }, query);
  if (scroll.value) scroll.value.scrollTop = 0;
}

async function history(entry: Entry) {
  try {
    revisions.value = await fetchHistory(entry.id);
    image.value = "";
    viewer.value = true;
  } catch { ElMessage.error("历史记录读取失败"); }
}
async function receipt(entry: Entry) {
  try {
    image.value = (await fetchEntry(entry.id)).receipt ?? "";
    revisions.value = [];
    viewer.value = !!image.value;
    if (!image.value) ElMessage.warning("凭证已移除");
  } catch { ElMessage.error("凭证读取失败"); }
}
async function toggle(entry: Entry) {
  if (!entry.deleted) {
    try { await ElMessageBox.confirm("将「" + entry.description + "」移到已删除？", "删除账目"); }
    catch { return; }
  }
  loading.value = true;
  try {
    await toggleDeleted(entry);
    composer.value?.clear();
    await load(state.value?.book, period.value);
    ElMessage.success(entry.deleted ? "已恢复" : "已删除");
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : "操作失败");
  } finally {
    loading.value = false;
  }
}

async function quick() {
  if (route.query.quick !== "1" || !state.value) return;
  tab.value = "明细";
  await nextTick();
  composer.value?.focus();
  router.replace("/ledger");
}
watch(() => route.query.quick, quick);

function viewport() {
  const visible = window.visualViewport;
  if (!visible || !scroll.value) return;
  const shell = scroll.value.closest<HTMLElement>(".app-shell");
  shell?.style.setProperty("--ledger-height", visible.height + visible.offsetTop + "px");
}
onMounted(async () => {
  viewport();
  window.visualViewport?.addEventListener("resize", viewport);
  window.visualViewport?.addEventListener("scroll", viewport);
  const link = takeLookup();
  if (link) await show(link.query, link.trend);
  else await load();
  quick();
});
onBeforeUnmount(() => {
  window.visualViewport?.removeEventListener("resize", viewport);
  window.visualViewport?.removeEventListener("scroll", viewport);
  scroll.value?.closest<HTMLElement>(".app-shell")?.style.removeProperty("--ledger-height");
});
</script>

<style scoped>
.ledger {
  display: flex;
  flex-direction: column;
  gap: var(--zj-space-3);
  height: 100%;
  overflow-wrap: anywhere;
  font-variant-numeric: tabular-nums;
}
.scroll { flex: 1; min-height: 0; overflow: auto; padding: 0 var(--zj-space-1) var(--zj-space-4); }
.page-header, .row { display: flex; gap: var(--zj-space-2); flex-wrap: wrap; align-items: center; }
.page-title { margin-right: auto; }
.row .el-button, .page-header .el-button { margin: 0; }
.period { margin-bottom: var(--zj-space-2); }
.ledger :deep(h2) {
  font-family: var(--zj-serif);
  font-size: var(--zj-text-heading-sm);
  margin: var(--zj-space-5) 0 var(--zj-space-2);
}
.ledger :deep(select), .ledger :deep(input:not([class])) {
  min-width: 0;
  max-width: 100%;
  font: inherit;
  border: 1px solid var(--zj-line);
  border-radius: var(--zj-radius-sm);
  padding: var(--zj-space-1) var(--zj-space-2);
  height: var(--zj-control-height-sm);
  color: var(--zj-ink-900);
  background: var(--zj-surface);
}
.totals {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  color: var(--zj-pine-700);
  background: var(--zj-pine-50);
  padding: var(--zj-space-4);
  gap: var(--zj-space-2);
  border-block: 1px solid var(--zj-line);
  font-size: var(--zj-text-body-sm);
}
.totals strong { display: block; font-size: var(--zj-text-heading-sm); margin-top: var(--zj-space-1); }
.filters .el-input { flex: 1 1 var(--zj-width-ai-select); }
.muted { color: var(--zj-ink-600); font: var(--zj-text-body-sm) var(--zj-sans); }
.positive { color: var(--zj-pine-600); }
article {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto auto;
  align-items: center;
  gap: var(--zj-space-3);
  padding: var(--zj-space-3) 0;
  border-bottom: 1px solid var(--zj-line);
}
img { max-width: 100%; }
@media (max-width: 720px) {
  article { grid-template-columns: minmax(0, 1fr) minmax(0, auto); }
  .buttons { grid-column: 1 / -1; justify-content: end; }
  .page-header { margin-bottom: var(--zj-space-3); }
  .ledger :deep(input) { font-size: var(--zj-text-heading-sm); }
}
</style>

<template>
  <section class="composer" aria-label="记一笔">
    <div role="status">
      <span v-if="lastText">「{{ lastText }}」</span>
      <strong v-if="progress">{{ progress }}</strong>
      <div v-if="saved.length">
        <strong>{{ books[target] }} · 已记 {{ saved.length }} 笔</strong>
        <el-button link type="primary" :disabled="locked" @click="undo">整组撤销</el-button>
        <div v-for="entry in saved" :key="entry.id" class="row">
          {{ entry.description }} · {{ types[entry.type] }} {{ money(entry.amount) }}
          <el-button link :disabled="locked" @click="edit(entry)">修改</el-button>
          <el-button v-if="entry.type === 'EXPENSE'" link @click="router.push('/inventory?action=inbound')">快捷入库</el-button>
        </div>
      </div>
      <LedgerAsk v-if="answer" :result="answer" @show="(query, trend) => emit('show', query, trend)" />
    </div>
    <div v-if="question" class="row">
      <strong>{{ books[target] }} · {{ question }}</strong>
      <el-button link type="primary" @click="revise" :disabled="locked">修改原文</el-button>
      <el-button link type="primary" @click="preview = true" :disabled="locked">预览整组</el-button>
      <el-button link @click="clear" :disabled="locked">取消</el-button>
    </div>
    <p v-if="error && !preview" role="alert">{{ error }}</p>
    <form @submit.prevent="parse()" class="row">
      <el-input ref="editor" v-model="text" :disabled="locked" aria-label="一句话记账"
        :placeholder="question ? '请补充信息' : '午饭 25，打车 32'" clearable />
      <el-button type="primary" native-type="submit" :disabled="locked || !text.trim()">{{ question ? "补充" : "记账" }}</el-button>
    </form>
    <div class="row actions">
      <span>{{ books[state.book] }}</span>
      <LedgerVoice :disabled="!!progress || preview" @text="parse" @busy="voiceBusy = $event" />
      <el-button link type="primary" :disabled="locked" @click="manual()">手动录入</el-button>
    </div>
    <el-dialog v-model="preview" width="min(94%, var(--zj-width-ai-form))" :title="editing ? '修改账目' : '确认入账'"
      :before-close="close" :close-on-click-modal="false" destroy-on-close>
      <form @submit.prevent="save">
        <strong>{{ books[target] }} · {{ editing?.displayName ?? '本人' }} · {{ items.length }} 笔</strong>
        <p v-if="question">{{ question }}</p>
        <fieldset class="drafts" :disabled="!!progress" @input="duplicate = false">
          <div v-for="(_, index) in items" :key="index">
            <el-button v-if="items.length > 1" link @click="items.splice(index, 1); duplicate = false" :disabled="!!uploads">移除第 {{ index + 1 }} 笔</el-button>
            <EntryFields v-model="items[index]" :categories="categories" :expenses="expenses" @reading="uploads += $event" />
          </div>
        </fieldset>
        <div v-if="!editing" class="row">
          <el-button link @click="items.push(blank()); duplicate = false" :disabled="locked">再加一笔</el-button>
          净支出 {{ money(expense(items)) }}
        </div>
        <p v-if="duplicate" role="alert">近期有相同账目，可能重复。确认仍要入账吗？</p>
        <p v-if="error" role="alert">{{ error }}</p>
        <div class="row actions">
          <el-button @click="close" :disabled="locked || !!uploads">{{ question ? '返回补充' : '取消' }}</el-button>
          <el-button native-type="submit" type="primary" :loading="!!progress" :disabled="!!uploads || !!question">
            {{ editing ? "保存修改" : duplicate ? "仍然入账" : "确认入账" }}
          </el-button>
        </div>
      </form>
    </el-dialog>
  </section>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from "vue";
import { useRouter } from "vue-router";
import { ElMessage } from "element-plus";
import { ApiError } from "../../api/http";
import { createEntries, fetchEntry, fetchLedger, parseEntries, undoBatch, updateEntry } from "../../api/ledger";
import type { Book, Draft, Entry, LedgerState, QueryResult } from "../../types/ledger";
import { books, entryKey, expense, money, types } from "./format";
import LedgerVoice from "./LedgerVoice.vue";
import EntryFields from "./EntryFields.vue";
import LedgerAsk from "./LedgerAsk.vue";

const props = defineProps<{ state: LedgerState }>();
const emit = defineEmits<{
  refresh: [book: Book, date?: string];
  show: [query: QueryResult, trend: boolean];
  lock: [busy: boolean];
}>();
const router = useRouter();
const editor = ref<{ focus(): void }>();
const text = ref("");
const progress = ref("");
const error = ref("");
const lastText = ref("");
const voiceBusy = ref(false);
const uploads = ref(0);
const locked = computed(() => !!progress.value || voiceBusy.value);
const preview = ref(false);
const question = ref("");
const duplicate = ref(false);
const items = ref<Draft[]>([]);
const target = ref(props.state.book);
const other = ref<LedgerState>();
const source = computed(() => target.value === props.state.book ? props.state : other.value);
const categories = computed(() => source.value?.categories ?? []);
const expenses = computed(() => source.value?.entries.filter(e => e.type === "EXPENSE" && !e.deleted && e.id !== editing.value?.id) ?? []);
const saved = ref<Entry[]>([]);
const editing = ref<Entry>();
const answer = ref<QueryResult>();
let retry: { key: string; fingerprint: string } | undefined;
let disposed = false;
onBeforeUnmount(() => { disposed = true; });
watch(locked, value => emit("lock", value));
watch(() => props.state.book, book => {
  if (book !== target.value) clear();
});

function clear() {
  preview.value = duplicate.value = false;
  error.value = question.value = text.value = lastText.value = "";
  saved.value = [];
  items.value = [];
  editing.value = answer.value = other.value = retry = undefined;
  target.value = props.state.book;
}

function revise() {
  const original = lastText.value;
  clear();
  text.value = original;
  editor.value?.focus();
}

function close() {
  if (locked.value || uploads.value) return;
  if (question.value && !duplicate.value) preview.value = false;
  else clear();
}

function blank(): Draft {
  return { description: "", type: "EXPENSE", amount: 0, date: props.state.today, category: "" };
}

function manual(original?: Entry) {
  const description = text.value;
  clear();
  items.value = original
    ? [{ ...blank(), type: "REFUND", refundOf: original.id, category: original.category, description: original.description, amount: original.amount }]
    : [{ ...blank(), description }];
  preview.value = true;
}

async function edit(entry: Entry) {
  clear();
  progress.value = "读取账目…";
  try {
    const full = await fetchEntry(entry.id);
    const { date, type, amount, category, description, merchant, payment, tags, note, receipt, refundOf } = full;
    editing.value = full;
    items.value = [{ date, type, amount, category, description, merchant, payment, tags, note, receipt, refundOf }];
    preview.value = true;
  } catch {
    error.value = "无法读取账目，请刷新后重试";
  } finally {
    progress.value = "";
  }
}

async function parse(voice?: string) {
  const input = voice ?? text.value.trim();
  if (!input || progress.value) return;
  const followup = !!question.value;
  if (!followup) clear();
  const sentence = followup ? lastText.value + "，补充：" + input : input;
  text.value = input;
  error.value = "";
  progress.value = "正在解析…";
  try {
    const result = await parseEntries(target.value, sentence);
    if (disposed) return;
    if (result.book !== props.state.book && !result.query) other.value = await fetchLedger(result.book);
    if (disposed) return;
    clearResult(result.book, sentence);
    if (result.query) {
      answer.value = result.query;
      return;
    }
    items.value = result.items.length ? result.items : [blank()];
    question.value = result.question ?? "";
    if (question.value) return;
    if (followup || items.value.some(i => !i.description || !(i.amount > 0) || !i.date || !i.category)) {
      preview.value = true;
      return;
    }
    await save();
  } catch (e) {
    error.value = (e instanceof ApiError ? e.message : "解析失败") + "，可手动录入";
  } finally {
    progress.value = "";
  }
}

function clearResult(book: Book, sentence: string) {
  target.value = book;
  lastText.value = sentence;
  duplicate.value = false;
  question.value = text.value = "";
}

async function save() {
  if (question.value || uploads.value || progress.value === "正在保存…") return;
  error.value = "";
  progress.value = "正在保存…";
  const date = items.value[0].date;
  try {
    if (editing.value) {
      await updateEntry(editing.value, items.value[0]);
      saved.value = [];
      ElMessage.success("修改已保存");
    } else {
      const fingerprint = JSON.stringify([target.value, items.value, duplicate.value]);
      if (retry?.fingerprint !== fingerprint) retry = { key: entryKey(), fingerprint };
      saved.value = await createEntries(target.value, items.value, duplicate.value, retry.key);
      retry = undefined;
    }
    preview.value = duplicate.value = false;
    question.value = "";
    emit("refresh", target.value, date);
  } catch (e) {
    preview.value = true;
    if (e instanceof ApiError && e.errorCode === "ledger_duplicate") duplicate.value = true;
    else error.value = e instanceof ApiError ? e.message : "保存结果未知，请重试";
  } finally {
    progress.value = "";
  }
}

async function undo() {
  progress.value = "正在撤销…";
  try {
    await undoBatch(saved.value[0].batchId);
    clear();
    emit("refresh", props.state.book);
    ElMessage.success("已撤销");
  } catch {
    error.value = "撤销失败，请刷新查看最新账目";
  } finally {
    progress.value = "";
  }
}

defineExpose({ edit, manual, clear, focus: () => editor.value?.focus() });
</script>

<style scoped>
.composer {
  display: grid;
  gap: var(--zj-space-2);
  background: var(--zj-surface);
  padding: var(--zj-space-3) var(--zj-space-4);
  border-radius: var(--zj-radius-md);
  box-shadow: var(--zj-shadow-md);
  font-size: var(--zj-text-body-sm);
  overflow-wrap: anywhere;
}
[role="status"]:empty { display: none; }
[role="status"] { max-height: 16dvh; overflow: auto; }
[role="alert"] { color: var(--zj-danger); }
.row { display: flex; align-items: center; gap: var(--zj-space-2); flex-wrap: wrap; }
.row .el-input { flex: 1; }
.actions { justify-content: space-between; margin-top: var(--zj-space-1); }
.drafts { padding: 0; border: none; margin: var(--zj-space-2) 0; min-width: 0; }
.drafts > div + div { border-top: 1px solid var(--zj-line); padding-top: var(--zj-space-2); }
</style>

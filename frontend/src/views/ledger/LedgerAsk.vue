<template>
  <div class="ask">
    <form v-if="!result" @submit.prevent="ask">
      <select v-if="!book" v-model="selected" aria-label="查账范围" :disabled="busy">
        <option v-for="(label, value) in books" :key="value" :value="value">{{ label }}</option>
      </select>
      <el-input v-model="question" placeholder="这个月外卖花了多少钱？" aria-label="查账问题" :disabled="busy" />
      <el-button native-type="submit" type="primary" :loading="busy" :disabled="!question.trim()">查账</el-button>
    </form>
    <div v-if="answer" role="status">
      <p>{{ books[answer.book] }} · {{ answer.from }} 至 {{ answer.to }} · {{ answer.stats.count }} 笔</p>
      {{ answer.answer }}
      <p v-if="answer.queriedAt">查询于 {{ new Date(answer.queriedAt).toLocaleString("zh-CN") }}</p>
      <div>
        <el-button link type="primary" @click="open(answer, false)">查看明细</el-button>
        <el-button link type="primary" @click="open(answer, true)">查看趋势</el-button>
      </div>
    </div>
    <p v-if="error" role="alert">{{ error }}</p>
  </div>
</template>

<script setup lang="ts">
import { computed, ref } from "vue";
import { useRouter } from "vue-router";
import { askLedger } from "../../api/ledger";
import type { Book, QueryResult } from "../../types/ledger";
import { books, linkLookup } from "./format";

const props = defineProps<{ book?: Book; result?: QueryResult }>();
const emit = defineEmits<{ show: [query: QueryResult, trend: boolean] }>();
const router = useRouter();
const selected = ref<Book>("PERSONAL");
const question = ref("");
const busy = ref(false);
const error = ref("");
const response = ref<QueryResult>();
const answer = computed(() => props.result ?? response.value);

async function ask() {
  if (!question.value.trim() || busy.value) return;
  busy.value = true;
  error.value = "";
  response.value = undefined;
  try {
    response.value = await askLedger(props.book ?? selected.value, question.value.trim());
  } catch (e) {
    error.value = e instanceof Error ? e.message : "查账失败，请稍后重试";
  } finally {
    busy.value = false;
  }
}

function open(query: QueryResult, trend: boolean) {
  if (props.book || props.result) emit("show", query, trend);
  else {
    linkLookup(query, trend);
    router.push("/ledger");
  }
}
</script>

<style scoped>
.ask { overflow-wrap: anywhere; }
form { display: flex; flex-wrap: wrap; gap: var(--zj-space-2); }
.el-input { flex: 1 1 var(--zj-candidate-label-min-width); }
select {
  font: inherit;
  color: var(--zj-pine-700);
  background: var(--zj-pine-50);
  border: 1px solid var(--zj-line);
  border-radius: var(--zj-radius-sm);
}
p { color: var(--zj-ink-600); font-size: var(--zj-text-body-sm); }
</style>

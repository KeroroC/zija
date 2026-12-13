<template>
  <fieldset class="fields">
    <label>类型
      <select v-model="item.type" @change="changeType">
        <option v-for="(label, key) in types" :key="key" :value="key">{{ label }}</option>
      </select>
    </label>
    <label>金额（元）
      <input v-model.number="item.amount" type="number" inputmode="decimal" step="0.01" min="0.01" required />
    </label>
    <label>日期<input v-model="item.date" type="date" required /></label>
    <label>收支分类
      <select v-model="item.category" required :disabled="!!item.refundOf">
        <option value="">请选择</option>
        <option v-for="name in categories" :key="name">{{ name }}</option>
      </select>
    </label>
    <label class="wide">摘要<input v-model.trim="item.description" required /></label>
    <label v-if="item.type === 'REFUND'" class="wide">关联原支出
      <select v-model="item.refundOf" @change="link">
        <option :value="undefined">单独记录</option>
        <option v-if="item.refundOf && !expenses.some(e => e.id === item.refundOf)" :value="item.refundOf">已关联其他时段支出</option>
        <option v-for="entry in expenses" :key="entry.id" :value="entry.id">{{ entry.date }} · {{ entry.description }} · {{ money(entry.amount) }}</option>
      </select>
    </label>
    <details class="wide" :open="!!(item.receipt || item.note || item.merchant || item.payment || item.tags)">
      <summary>商家、支付方式、备注、标签与凭证</summary>
      <div class="fields">
        <label>商家<input v-model.trim="item.merchant" /></label>
        <label>支付方式<input v-model.trim="item.payment" /></label>
        <label>备注<input v-model.trim="item.note" /></label>
        <label>标签<input v-model.trim="item.tags" /></label>
        <label class="wide">凭证图片（PNG 或 JPEG，最多 1 MB）
          <input type="file" accept="image/png,image/jpeg" @change="upload" :disabled="reading" />
        </label>
        <template v-if="item.receipt">
          <img :src="item.receipt" alt="凭证图片" />
          <el-button @click="item.receipt = null">移除凭证</el-button>
        </template>
      </div>
    </details>
  </fieldset>
</template>

<script setup lang="ts">
import { ref } from "vue";
import { ElMessage } from "element-plus";
import type { Draft, Entry } from "../../types/ledger";
import { money, readData, types } from "./format";

const props = defineProps<{ categories: string[]; expenses: Entry[] }>();
const item = defineModel<Draft>({ required: true });
const reading = ref(false);
const emit = defineEmits<{ reading: [change: number] }>();

function changeType() {
  item.value.refundOf = undefined;
  if (item.value.type === "INCOME") item.value.category = "收入";
  else if (item.value.category?.startsWith("收入")) item.value.category = "";
}

function link() {
  const original = props.expenses.find(e => e.id === item.value.refundOf);
  if (original) item.value.category = original.category;
}

async function upload(event: Event) {
  const input = event.target as HTMLInputElement;
  const file = input.files?.[0];
  input.value = "";
  if (!file) return;
  if (!["image/png", "image/jpeg"].includes(file.type) || file.size > 1024 * 1024) {
    ElMessage.error("请使用不超过 1 MB 的 PNG 或 JPEG 图片");
    return;
  }
  reading.value = true;
  emit("reading", 1);
  try {
    item.value.receipt = await readData(file);
  } catch {
    ElMessage.error("凭证读取失败");
  } finally {
    reading.value = false;
    emit("reading", -1);
  }
}
</script>

<style scoped>
.fields {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--zj-space-3);
  border: none;
  min-width: 0;
  margin: 0;
  padding: var(--zj-space-3) 0;
}
label { display: grid; gap: var(--zj-space-1); min-width: 0; }
.wide { grid-column: 1 / -1; }
img { max-width: 100%; }
summary { cursor: pointer; color: var(--zj-pine-600); }
</style>

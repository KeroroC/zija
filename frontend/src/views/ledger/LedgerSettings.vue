<template>
  <section>
    <h2>我的默认账本</h2>
    <el-radio-group :model-value="state.defaultBook" :disabled="busy" @change="value => submit({ defaultBook: value as Book })">
      <el-radio v-for="(label, key) in books" :key="key" :value="key">{{ label }}</el-radio>
    </el-radio-group>
    <h2>收支分类</h2>
    <form @submit.prevent="submit({ category: parent ? parent + '/' + name : name })">
      <select v-model="parent" aria-label="上级分类">
        <option value="">新增一级分类</option>
        <option v-for="label in roots" :key="label">{{ label }}</option>
      </select>
      <input v-model.trim="name" placeholder="分类名称" pattern="[^/]+" required />
      <el-button native-type="submit" :disabled="busy || !name">添加</el-button>
    </form>
    <details>
      <summary>全部分类（{{ state.categories.length }}）</summary>
      <p v-for="root in roots" :key="root">
        <strong>{{ root }}</strong>
        {{ state.categories.filter(c => c.startsWith(root + "/")).map(c => c.split("/")[1]).join("、") }}
      </p>
    </details>
    <h2>我的分类纠正</h2>
    <form @submit.prevent="submit({ description, correction })">
      <input v-model.trim="description" placeholder="账目摘要" required />
      <select v-model="correction" aria-label="纠正后的分类" required>
        <option value="">选择分类</option>
        <option v-for="category in state.categories" :key="category">{{ category }}</option>
      </select>
      <el-button native-type="submit" :disabled="busy || !description || !correction">保存</el-button>
    </form>
    <p v-for="(category, label) in state.rules" :key="label">
      {{ label }} → {{ category }}
      <el-button link type="primary" @click="description = label; correction = category">修改</el-button>
      <el-button link :disabled="busy" @click="submit({ description: label, correction: '' })">删除</el-button>
    </p>
  </section>
</template>

<script setup lang="ts">
import { computed, ref } from "vue";
import { ElMessage } from "element-plus";
import { saveSettings } from "../../api/ledger";
import type { Book, LedgerState, Settings } from "../../types/ledger";
import { books } from "./format";

const props = defineProps<{ state: LedgerState }>();
const emit = defineEmits<{ refresh: [book: Book] }>();
const busy = ref(false);
const roots = computed(() => props.state.categories.filter(c => !c.includes("/")));
const parent = ref("");
const name = ref("");
const description = ref("");
const correction = ref("");

async function submit(settings: Settings) {
  const book = props.state.book;
  busy.value = true;
  try {
    await saveSettings(book, settings);
    if (settings.category) name.value = "";
    if (settings.description) description.value = correction.value = "";
    if (book === props.state.book) emit("refresh", book);
    ElMessage.success("已保存");
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : "保存失败");
  } finally {
    busy.value = false;
  }
}
</script>

<style scoped>
form { display: flex; flex-wrap: wrap; gap: var(--zj-space-2); margin-bottom: var(--zj-space-3); }
summary { cursor: pointer; color: var(--zj-pine-600); }
</style>

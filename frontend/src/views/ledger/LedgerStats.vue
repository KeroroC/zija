<template>
  <section class="stats">
    <div>
      <h2>支出变化</h2>
      <p v-for="(amount, name) in { 环比: stats.previousExpense, 同比: stats.yearAgoExpense }" :key="name">
        {{ name }} · {{ money(amount) }} → {{ money(stats.expense) }}
        <b>{{ difference(amount) }}</b>
      </p>
    </div>
    <div>
      <h2>收支趋势</h2>
      <div class="trend">
        <div v-for="[date, point] in trend" :key="date">
          <span>{{ date }}</span>
          <div class="tracks">
            <i :style="{ width: width(point.expense, peak) }"></i>
            <i class="income" :style="{ width: width(point.income, peak) }"></i>
          </div>
          <div>支 {{ money(point.expense) }}<br />收 {{ money(point.income) }}</div>
        </div>
        <span v-if="!trend.length">暂无收支</span>
      </div>
    </div>
    <div v-for="group in distributions" :key="group.title">
      <h2>{{ group.title }}</h2>
      <button type="button" v-for="[label, amount] in group.rows" :key="label" @click="emit('details', label, group.member)">
        <span>{{ label }}</span>
        <i :style="{ width: width(amount, group.peak) }"></i>
        <span>{{ money(amount) }} · {{ share(amount) }}</span>
      </button>
      <span v-if="!group.rows.length">暂无支出</span>
    </div>
    <div>
      <h2>单笔消费排行</h2>
      <p v-for="(entry, i) in top" :key="entry.id">
        {{ i + 1 }} · {{ entry.date }} · {{ entry.description }} <b>{{ money(entry.amount) }}</b>
      </p>
      <span v-if="!top.length">暂无支出</span>
    </div>
  </section>
</template>

<script setup lang="ts">
import { computed } from "vue";
import type { Entry, Stats } from "../../types/ledger";
import { money } from "./format";

const props = defineProps<{ stats: Stats; entries: Entry[]; shared: boolean }>();
const emit = defineEmits<{ details: [label: string, member: boolean] }>();
const trend = computed(() => Object.entries(props.stats.trend).sort(([a], [b]) => a.localeCompare(b)));
const peak = computed(() => Math.max(...trend.value.flatMap(([, p]) => [Math.abs(p.expense), p.income]), 1));
const top = computed(() => props.entries.filter(e => e.type === "EXPENSE").sort((a, b) => b.amount - a.amount).slice(0, 10));

function distribution(title: string, totals: Record<string, number>, member: boolean) {
  const rows = Object.entries(totals).sort((a, b) => b[1] - a[1]);
  return { title, rows, member, peak: Math.max(...rows.map(([, n]) => Math.abs(n)), 1) };
}
const distributions = computed(() => {
  const groups = [distribution("分类消费占比", props.stats.byCategory, false)];
  if (props.shared) groups.push(distribution("成员消费分布", props.stats.byMember, true));
  return groups;
});

function width(n: number, max: number) {
  return Math.abs(n) / max * 100 + "%";
}
function share(amount: number) {
  return props.stats.expense > 0 ? (amount / props.stats.expense * 100).toFixed(1) + "%" : "—";
}
function difference(base: number) {
  const delta = props.stats.expense - base;
  const rate = base > 0 ? "（" + Math.abs(delta / base * 100).toFixed(1) + "%）" : "";
  return delta === 0 ? "持平" : (delta > 0 ? "增加 " : "减少 ") + money(Math.abs(delta)) + rate;
}
</script>

<style scoped>
.stats {
  display: grid;
  gap: var(--zj-space-5);
  grid-template-columns: repeat(auto-fit, minmax(min(100%, var(--zj-width-ai-secret)), 1fr));
}
.stats > div { min-width: 0; }
button, .trend > div {
  display: grid;
  grid-template-columns: 28% 1fr auto;
  align-items: center;
  gap: var(--zj-space-2);
  text-align: left;
  width: 100%;
  padding: var(--zj-space-2) 0;
  color: inherit;
  background: none;
  border: 0;
  font: inherit;
  font-size: var(--zj-text-body-sm);
}
button { cursor: pointer; }
button:hover { color: var(--zj-pine-600); background: var(--zj-pine-50); }
i { display: block; height: var(--zj-space-2); background: var(--zj-pine-600); }
.income { background: var(--zj-ink-300); margin-top: var(--zj-space-1); }
.trend { max-height: var(--zj-width-ai-secret); overflow: auto; }
</style>

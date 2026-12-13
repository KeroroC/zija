<template>
  <button type="button" class="voice" :disabled="disabled || sending"
    @pointerdown="start" @pointermove="move" @pointerup="release"
    @pointercancel="cancel" @lostpointercapture="cancel" @contextmenu.prevent
    @keydown.space.prevent="begin()" @keyup.space.prevent="finish(false)" @keydown.esc="cancel" @blur="cancel">
    <el-icon><Microphone /></el-icon>
    {{ sending ? "转写中…" : !pressed ? "按住说话" : cancelling ? "松开取消" : recording ? "松开发送，上滑取消" : "请求麦克风…" }}
  </button>
</template>

<script setup lang="ts">
import { onBeforeUnmount, ref } from "vue";
import { Microphone } from "@element-plus/icons-vue";
import { ElMessage } from "element-plus";
import { transcribe } from "../../api/ledger";
import { readData } from "./format";

defineProps<{ disabled: boolean }>();
const emit = defineEmits<{ text: [value: string]; busy: [value: boolean] }>();
const pressed = ref(false);
const recording = ref(false);
const cancelling = ref(false);
const sending = ref(false);
let pointer: number | undefined;
let startY = 0;
let recorder: MediaRecorder | undefined;
let generation = 0;
let timeout: number;

function start(e: PointerEvent) {
  if (e.button !== 0 || pressed.value || e.isPrimary === false) return;
  (e.currentTarget as HTMLButtonElement).setPointerCapture(e.pointerId);
  pointer = e.pointerId;
  startY = e.clientY;
  begin();
}

function move(e: PointerEvent) {
  if (e.pointerId === pointer && startY - e.clientY > 48) cancelling.value = true;
}

function release(e: PointerEvent) {
  if (e.pointerId === pointer) {
    move(e);
    finish(cancelling.value);
  }
}

async function begin() {
  if (pressed.value || sending.value) return;
  pressed.value = true;
  emit("busy", true);
  const token = ++generation;
  let stream: MediaStream | undefined;
  try {
    stream = await navigator.mediaDevices.getUserMedia({ audio: true });
    if (generation !== token) {
      stream.getTracks().forEach(track => track.stop());
      return;
    }
    recorder = new MediaRecorder(stream);
    recorder.onerror = cancel;
    recorder.start();
    recording.value = true;
    timeout = window.setTimeout(() => {
      cancel();
      ElMessage.warning("录音已满一分钟，请分段重试");
    }, 60000);
  } catch {
    stream?.getTracks().forEach(track => track.stop());
    if (generation === token) {
      cancel();
      ElMessage.error("无法使用麦克风，请检查 HTTPS 和录音权限，或使用文字、手动记账");
    }
  }
}

function finish(discard: boolean) {
  if (!pressed.value) return;
  clearTimeout(timeout);
  pointer = undefined;
  pressed.value = recording.value = cancelling.value = false;
  const token = ++generation;
  const active = recorder;
  recorder = undefined;
  if (active && active.state !== "inactive") {
    if (!discard) {
      sending.value = true;
      active.ondataavailable = async ({ data }) => {
        try {
          const audio = (await readData(data)).split(",")[1];
          if (generation !== token) return;
          if (!audio) throw new Error();
          const { text } = await transcribe(audio);
          if (!text.trim()) throw new Error();
          if (generation === token) emit("text", text.trim());
        } catch {
          if (generation === token) ElMessage.error("语音转写失败，请改用文字或手动记账");
        } finally {
          sending.value = false;
          emit("busy", false);
        }
      };
    }
    active.stop();
  }
  active?.stream.getTracks().forEach(track => track.stop());
  if (!sending.value) emit("busy", false);
}

function cancel() { finish(true); }
onBeforeUnmount(() => {
  generation++;
  cancel();
});
</script>

<style scoped>
.voice {
  touch-action: none;
  user-select: none;
  -webkit-touch-callout: none;
  cursor: pointer;
  font: inherit;
  color: var(--zj-pine-700);
  border: none;
  border-radius: var(--zj-radius-sm);
  background: var(--zj-pine-50);
  padding: var(--zj-space-2) var(--zj-space-3);
}
.voice:active { background: var(--zj-pine-100); }
</style>

import { expect, test } from "@playwright/test";
import { readFileSync } from "node:fs";
import { ensureBootstrapped } from "./helpers";

test("本地语音 · 转写、解析、入账与整组撤销", async ({ page }) => {
  const recording = process.env.ZIJA_LEDGER_TEST_WAV;
  test.skip(!recording, "需要本地语音、Ollama 和中文示例录音");
  test.setTimeout(100_000);
  await page.addInitScript(wav => {
    navigator.mediaDevices.getUserMedia = async () => {
      const ctx = new AudioContext();
      await ctx.resume();
      const source = ctx.createBufferSource();
      source.buffer = await ctx.decodeAudioData(Uint8Array.from(atob(wav), c => c.charCodeAt(0)).buffer);
      const output = ctx.createMediaStreamDestination();
      source.connect(output);
      source.onended = () => document.body.dataset.played = "yes";
      source.start(ctx.currentTime + 0.3);
      return output.stream;
    };
  }, readFileSync(recording!, "base64"));
  await ensureBootstrapped(page);
  await page.goto("/ledger");
  const mic = page.getByRole("button", { name: "按住说话" });
  await mic.hover();
  await page.mouse.down();
  await expect(page.getByText("松开发送，上滑取消")).toBeVisible();
  await expect(page.locator("body")).toHaveAttribute("data-played", "yes", { timeout: 15000 });
  await page.mouse.up();
  const status = page.locator(".composer [role=status]");
  const correction = page.getByRole("button", { name: "修改原文" });
  await expect(status.getByText("已记 1 笔", { exact: false }).or(correction)).toBeVisible({ timeout: 70000 });
  const correctedText = process.env.ZIJA_LEDGER_TEST_CORRECTION;
  if (correctedText) {
    await expect(correction).toBeVisible();
    await expect(status).toContainText("21.5");
    await correction.click();
    await expect(page.getByLabel("一句话记账")).toHaveValue(/21\.5/);
    await page.getByLabel("一句话记账").fill(correctedText);
    await page.getByRole("button", { name: "记账", exact: true }).click();
  } else {
    await expect(correction).not.toBeVisible();
  }
  await expect(status).toContainText("已记 1 笔", { timeout: 40000 });
  await expect(status).toContainText("21.50");
  const source = await status.locator(".row").first().innerText();
  const row = page.getByRole("article").filter({ hasText: source.split(" · ")[0] }).first();
  await expect(row).toContainText("饮食");
  await status.getByRole("button", { name: "整组撤销" }).click();
  await expect(status).not.toContainText("已记 1 笔");
  await expect(row).toHaveCount(0);
});

test("记账 · 手动录入、账本切换、手机明细与恢复", async ({ page }) => {
  await ensureBootstrapped(page);
  await page.getByRole("menuitem", { name: "记账" }).click();
  const book = page.getByLabel("当前账本");
  await expect(book).toHaveValue("PERSONAL");
  const meal = "黄焖鸡米饭 " + Date.now();
  await page.getByRole("button", { name: "手动录入" }).click();
  const dialog = page.getByRole("dialog");
  await dialog.getByLabel("摘要").fill(meal);
  await dialog.getByLabel("金额").fill("21.50");
  await dialog.getByLabel("收支分类").selectOption("饮食");
  await dialog.getByRole("button", { name: "确认入账" }).click();
  const row = page.getByRole("article").filter({ hasText: meal });
  await expect(row).toContainText("21.50");
  await book.selectOption("SHARED");
  await expect(book).toHaveValue("SHARED");
  await expect(row).toHaveCount(0);
  await page.setViewportSize({ width: 390, height: 844 });
  await book.selectOption("PERSONAL");
  await expect(row).toBeVisible();
  await expect(page.getByLabel("一句话记账")).toBeInViewport();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);
  await row.getByRole("button", { name: "删除" }).click();
  await page.locator(".el-message-box__btns .el-button--primary").click();
  await expect(row).toHaveCount(0);
  await page.getByText("已删除", { exact: true }).first().click();
  await row.getByRole("button", { name: "恢复" }).click();
  await expect(row).toHaveCount(0);
  await page.getByText("已删除", { exact: true }).first().click();
  await expect(row).toContainText("21.50");
});

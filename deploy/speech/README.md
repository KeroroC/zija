# 本地语音转写

在独立测试栈设置 `ZIJA_WEB_URL` 和 `ZIJA_LEDGER_TEST_WAV`（一段消费 21.50 元的中文餐饮录音的绝对路径），运行 `npm --prefix frontend run test:e2e -- ledger.spec.ts`。默认要求自动入账并撤销。对预期出现追问的录音，另外设置 `ZIJA_LEDGER_TEST_CORRECTION` 为修正后的整句，单独验证修改原文后入账的路径。

浏览器录音需要 HTTPS 或 localhost，首次使用请允许麦克风权限。小型语音模型可能误识别菜名或品牌，请核对转写和入账结果，必要时用「修改」或「整组撤销」。凭证图片和账目历史随数据库备份，默认不会因账目软删除而清除。

先在宿主机准备完整的多语言 CTranslate2 Whisper 模型，例如 [faster-whisper-small](https://huggingface.co/Systran/faster-whisper-small/tree/main)。将 `.env` 的 `ZIJA_LEDGER_SPEECH_MODEL_DIR` 设为包含 `model.bin`、`config.json`、词表和 `tokenizer.json` 的目录，确保容器用户可读取。建议存放在仓库外。

运行 `docker compose --profile speech up -d --build`。首次构建镜像需要联网安装依赖。转写容器启动后仅连接内部网络，只读加载模型，不发布端口。停用可运行 `docker compose --profile speech stop speech`。默认关闭时仍可用输入法听写或手动记账。

转写服务只接收来自应用的短录音，支持 WebM、MP4、OGG、WAV 和 MP3。单次上限为 2 MiB 和 60 秒。录音在内存里处理，不保留文件。应用使用本地 Ollama 解析文字，需在系统设置中启用 AI。请为 Ollama 设置 `OLLAMA_NO_CLOUD=1`，并将应用的 `ZIJA_AI_OLLAMA_BASE_URL` 指向本地实例。Compose 使用宿主机上的 Ollama 时，Docker Desktop 可使用 `http://host.docker.internal:11434`。

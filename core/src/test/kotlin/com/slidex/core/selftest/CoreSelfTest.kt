package com.slidex.core.selftest

import com.slidex.core.agent.AgentLoopController
import com.slidex.core.agent.ScreenEnvironment
import com.slidex.core.fastpath.LocalCommandRouter
import com.slidex.core.json.MiniJson
import com.slidex.core.json.arr
import com.slidex.core.json.intOrNull
import com.slidex.core.json.obj
import com.slidex.core.language.EnglishCommandGate
import com.slidex.core.model.AgentAction
import com.slidex.core.model.AgentEvent
import com.slidex.core.model.AgentMode
import com.slidex.core.model.ApiStyle
import com.slidex.core.model.GlobalActionType
import com.slidex.core.model.GuideShape
import com.slidex.core.model.ProviderConfig
import com.slidex.core.model.ProviderId
import com.slidex.core.model.RectBounds
import com.slidex.core.model.SafetyDecision
import com.slidex.core.model.SafetySettings
import com.slidex.core.model.SafetyTier
import com.slidex.core.model.ScreenNode
import com.slidex.core.model.ScreenSnapshot
import com.slidex.core.providers.ActionJsonParser
import com.slidex.core.providers.AgentLlmClient
import com.slidex.core.providers.HttpRequest
import com.slidex.core.providers.HttpResponse
import com.slidex.core.providers.HttpTransport
import com.slidex.core.providers.ModelCapabilityFilter
import com.slidex.core.providers.MultiProviderClient
import com.slidex.core.providers.NetworkPolicyHelper
import com.slidex.core.providers.ProviderPolicyGuard
import com.slidex.core.providers.ProviderRegistry
import com.slidex.core.safety.PaymentBlockPolicy
import com.slidex.core.safety.SafetyEvaluator
import kotlinx.coroutines.runBlocking

/**
 * Exhaustive pure-Kotlin unit & mock-integration suite verifying every policy,
 * all 18 provider adapters, and end-to-end AgentLoopController flows.
 */
object CoreSelfTest {
    @JvmStatic
    fun main(args: Array<String>) = runBlocking {
        var passed = 0
        fun check(name: String, condition: Boolean, detail: String = "") {
            if (!condition) throw AssertionError("FAIL [$name]: $detail")
            passed++
        }

        // 1. English-only gate (including paired vs stray quotes + Hinglish/scripts)
        check("en_open", EnglishCommandGate.evaluate("open WhatsApp").allowed)
        check("en_compound", EnglishCommandGate.evaluate("open WhatsApp and go to my friend chat and type \"hey bro\"").allowed)
        check("en_quoted_foreign_ok", EnglishCommandGate.evaluate("type \"hola amigo\"").allowed)
        check("en_apostrophe_ok", EnglishCommandGate.evaluate("open friend's chat").allowed)
        check("en_stray_quote_safe", EnglishCommandGate.evaluate("open Chrome\"").allowed)
        check("en_double_tap", EnglishCommandGate.evaluate("double tap photo").allowed)
        check("en_box", EnglishCommandGate.evaluate("box settings icon").allowed)
        check("en_dark_mode", EnglishCommandGate.evaluate("turn on dark mode").allowed)
        check("hi_devanagari_block", !EnglishCommandGate.evaluate("व्हाट्सएप खोलो").allowed)
        check("hinglish_block_1", !EnglishCommandGate.evaluate("WhatsApp kholo aur message bhejo").allowed)
        check("hinglish_block_2", !EnglishCommandGate.evaluate("bhai mere dost ko message kar").allowed)
        check("hinglish_block_3", !EnglishCommandGate.evaluate("mera wifi on karo").allowed)
        check("spanish_block", !EnglishCommandGate.evaluate("abre WhatsApp por favor").allowed)
        check("french_block", !EnglishCommandGate.evaluate("ouvre les parametres").allowed)
        check("empty_block", !EnglishCommandGate.evaluate("   ").allowed)

        // 2. Payment Tier-0 hard block
        check("pay_cmd_gpay", PaymentBlockPolicy.isBlockedCommand("open Google Pay") != null)
        check("pay_cmd_send_money", PaymentBlockPolicy.isBlockedCommand("send money to John") != null)
        check("pay_cmd_upi", PaymentBlockPolicy.isBlockedCommand("enter upi pin 1234") != null)
        check("pay_cmd_rs", PaymentBlockPolicy.isBlockedCommand("transfer 500 to Raj") != null)
        check("pay_cmd_normal_ok", PaymentBlockPolicy.isBlockedCommand("open WhatsApp and type hey bro") == null)
        check("pay_pkg_gpay", PaymentBlockPolicy.isBlockedPackage("com.google.android.apps.nbu.paisa.user"))
        check("pay_pkg_phonepe", PaymentBlockPolicy.isBlockedPackage("com.phonepe.app"))
        check("pay_pkg_paytm", PaymentBlockPolicy.isBlockedPackage("net.one97.paytm"))
        check("pay_pkg_whatsapp_ok", !PaymentBlockPolicy.isBlockedPackage("com.whatsapp"))
        check("pay_screen_upi", PaymentBlockPolicy.isPaymentScreen("com.example.shop", "Enter UPI PIN and Proceed to pay ₹499"))
        check("pay_btn", PaymentBlockPolicy.isPaymentTargetLabel("Pay ₹299"))
        check("pay_btn_normal_ok", !PaymentBlockPolicy.isPaymentTargetLabel("Send"))

        // 3. Two-tier safety evaluator (Tap, DoubleTap, LongPress, OpenApp)
        val settings = SafetySettings()
        val snapNormal = ScreenSnapshot(
            packageName = "com.whatsapp",
            activityName = "",
            screenWidth = 1080,
            screenHeight = 2400,
            nodes = listOf(ScreenNode(1, "Send", "", "send", "Button", "com.whatsapp", RectBounds(900, 1800, 1020, 1920), true, false, false, false))
        )
        check(
            "tier2_send_tap",
            SafetyEvaluator.evaluateAction(AgentAction.Tap(960, 1860, "Send", "com.whatsapp"), snapNormal, settings).tier == SafetyTier.TIER_2_CONFIRM
        )
        check(
            "tier2_send_double_tap",
            SafetyEvaluator.evaluateAction(AgentAction.DoubleTap(960, 1860, "Send", "com.whatsapp"), snapNormal, settings).tier == SafetyTier.TIER_2_CONFIRM
        )
        check(
            "tier0_pay_double_tap_on_checkout",
            SafetyEvaluator.evaluateAction(
                AgentAction.DoubleTap(500, 1500, "Pay ₹100", "com.shop"),
                snapNormal.copy(packageName = "com.phonepe.app"),
                settings.copy(confirmSendMessage = false)
            ).tier == SafetyTier.TIER_0_HARD_BLOCK
        )
        check(
            "tier1_send_when_toggle_off",
            SafetyEvaluator.evaluateAction(AgentAction.Tap(960, 1860, "Send", "com.whatsapp"), snapNormal, settings.copy(confirmSendMessage = false)).tier == SafetyTier.TIER_1_AUTO
        )
        check(
            "tier0_gpay_open_non_bypassable",
            SafetyEvaluator.evaluateAction(AgentAction.OpenApp("GPay"), snapNormal, settings.copy(confirmSendMessage = false, confirmDelete = false, confirmUninstall = false)).tier == SafetyTier.TIER_0_HARD_BLOCK
        )

        // 4. Non-Chinese provider/model/domain/spoof guard
        val blockedModels = listOf(
            "deepseek/deepseek-r1", "  DEEPSEEK-CHAT  ", "Qwen/Qwen2.5-72B-Instruct",
            "qwen3:8b", "qwq-32b", "zai-org/glm-4.5", "THUDM/chatglm3-6b",
            "baichuan2-13b", "internlm/internlm2.5", "MiniMax/MiniMax-M1",
            "moonshotai/kimi-k2", "bytedance/doubao-1.5", "tencent/hunyuan",
            "baidu/ernie-4.5", "stepfun/step-2", "01-ai/yi-large",
            "sensetime/sensenova", "iflytek/spark", "xiaomi/mimo-v2", "meituan/longcat"
        )
        for (m in blockedModels) {
            check("block_model_$m", ProviderPolicyGuard.checkModelAllowed(m) != null, "Expected block for $m")
        }
        val allowedModels = listOf(
            "gemini-2.5-flash", "gpt-4.1-mini", "claude-haiku-4-5",
            "llama-3.3-70b-versatile", "mistral-small-latest", "grok-3-mini",
            "nvidia/llama-3.3-nemotron-super-49b-v1", "gemma3:4b", "command-a-03-2025"
        )
        for (m in allowedModels) {
            check("allow_model_$m", ProviderPolicyGuard.checkModelAllowed(m) == null, "Unexpected block for $m")
        }
        val orSpec = ProviderRegistry.get(ProviderId.OPENROUTER)
        check(
            "block_cn_host",
            !ProviderPolicyGuard.validate(orSpec, ProviderConfig(ProviderId.OPENROUTER, apiKey = "k"), "https://api.deepseek.com/v1/chat/completions", "gpt-4o").allowed
        )
        check(
            "block_userinfo_spoof",
            !ProviderPolicyGuard.validate(ProviderRegistry.get(ProviderId.OPENAI), ProviderConfig(ProviderId.OPENAI, apiKey = "k"), "https://api.openai.com@evil.cn/v1/chat/completions", "gpt-4o").allowed
        )
        check(
            "block_dot_cn",
            !ProviderPolicyGuard.validate(ProviderRegistry.get(ProviderId.LOCAL_OPENAI_COMPAT), ProviderConfig(ProviderId.LOCAL_OPENAI_COMPAT), "https://example.cn/v1/chat/completions", "llama3").allowed
        )
        check(
            "allow_lan_ollama",
            ProviderPolicyGuard.validate(ProviderRegistry.get(ProviderId.OLLAMA_LOCAL), ProviderConfig(ProviderId.OLLAMA_LOCAL), "http://192.168.1.25:11434/api/chat", "llama3.2:3b").allowed
        )
        check("provider_count_18", ProviderRegistry.all.size == 18)

        // 5. Mock HTTP integration test across ALL 18 providers!
        val capturedRequests = mutableListOf<HttpRequest>()
        val mockTransport = object : HttpTransport {
            override suspend fun execute(request: HttpRequest): HttpResponse {
                capturedRequests.add(request)
                val body = when {
                    request.url.contains("generativelanguage.googleapis.com") ->
                        """{"candidates":[{"content":{"parts":[{"text":"{\"a\":\"done\"}"}]}}]}"""
                    request.url.contains("api.anthropic.com") ->
                        """{"content":[{"type":"text","text":"{\"a\":\"done\"}"}]}"""
                    request.url.contains("api.cohere.com") ->
                        """{"message":{"content":[{"type":"text","text":"{\"a\":\"done\"}"}]}}"""
                    request.url.contains("/api/chat") ->
                        """{"message":{"content":"{\"a\":\"done\"}"}}"""
                    request.url.contains("amazonaws.com") ->
                        """{"output":{"message":{"content":[{"text":"{\"a\":\"done\"}"}]}}}"""
                    request.url.contains("api.replicate.com") ->
                        """{"output":["{\"a\":\"done\"}"]}"""
                    else ->
                        """{"choices":[{"message":{"content":"{\"a\":\"done\"}"}}]}"""
                }
                return HttpResponse(200, body)
            }
        }
        val client = MultiProviderClient(mockTransport)
        for (spec in ProviderRegistry.all) {
            capturedRequests.clear()
            val cfg = ProviderConfig(
                providerId = spec.id,
                apiKey = if (spec.isLocal) "" else "test-key-123",
                baseUrl = if (spec.id == ProviderId.AZURE_FOUNDRY) "https://demo.openai.azure.com" else spec.defaultBaseUrl,
                model = spec.defaultModel
            )
            val res = client.testConnection(cfg)
            check("http_ok_${spec.id.wireId}", res.ok, res.message)
            check("http_called_${spec.id.wireId}", capturedRequests.size == 1)
            val req = capturedRequests.first()
            when (spec.apiStyle) {
                ApiStyle.GEMINI -> {
                    check("gemini_header", req.headers["x-goog-api-key"] == "test-key-123")
                    val payload = MiniJson.parseObject(req.body!!)
                    val budget = payload.obj("generationConfig")?.obj("thinkingConfig")?.intOrNull("thinkingBudget")
                    check("gemini_thinking_budget_zero", budget == 0, "Expected thinkingBudget=0, got $budget")
                }
                ApiStyle.ANTHROPIC -> {
                    check("anthropic_header", req.headers["x-api-key"] == "test-key-123")
                    check("anthropic_ver", req.headers.containsKey("anthropic-version"))
                }
                ApiStyle.AZURE_FOUNDRY -> {
                    check("azure_header", req.headers["api-key"] == "test-key-123")
                    check("azure_url", req.url.contains("/openai/deployments/${spec.defaultModel}/chat/completions"))
                }
                else -> Unit
            }
            if (spec.id == ProviderId.OPENROUTER) {
                val ignored = MiniJson.parseObject(req.body!!).obj("provider")?.arr("ignore")
                check("openrouter_ignore_injected", !ignored.isNullOrEmpty() && ignored.contains("DeepSeek"))
            }
        }

        // Verify blocked Chinese model causes ZERO HTTP calls
        capturedRequests.clear()
        val blockedRes = client.testConnection(
            ProviderConfig(ProviderId.OPENROUTER, apiKey = "k", model = "deepseek/deepseek-r1")
        )
        check("blocked_before_http", !blockedRes.ok && capturedRequests.isEmpty())

        // 6. Local fast-path router + new Skydive commands
        check("fp_back", LocalCommandRouter.tryRoute("go back", snapNormal) == AgentAction.Global(GlobalActionType.BACK))
        check("fp_stop", LocalCommandRouter.tryRoute("stop", snapNormal) is AgentAction.Done)
        check("fp_open", LocalCommandRouter.tryRoute("open WhatsApp", snapNormal) == AgentAction.OpenApp("WhatsApp"))
        check("fp_tap_node", LocalCommandRouter.tryRoute("tap Send", snapNormal) is AgentAction.Tap)
        check("fp_double_tap", LocalCommandRouter.tryRoute("double tap Send", snapNormal) is AgentAction.DoubleTap)
        check("fp_long_press", LocalCommandRouter.tryRoute("long press Send", snapNormal) is AgentAction.LongPress)
        check("fp_box_guide", (LocalCommandRouter.tryRoute("box Send", snapNormal) as? AgentAction.Guide)?.shape == GuideShape.RECT)
        check("fp_type_quoted", (LocalCommandRouter.tryRoute("type \"hey bro\"", snapNormal) as? AgentAction.TypeText)?.text == "hey bro")
        check("fp_type_submit", (LocalCommandRouter.tryRoute("type \"hey\" and press enter", snapNormal) as? AgentAction.TypeText)?.submitAfter == true)
        check("fp_clear", (LocalCommandRouter.tryRoute("clear text", snapNormal) as? AgentAction.TypeText)?.clearFirst == true)
        check("fp_compound_to_llm", LocalCommandRouter.tryRoute("open WhatsApp and type hey bro", snapNormal) == null)

        // 7. ActionJsonParser (double_tap + rect guide + markdown fence)
        check(
            "parser_double_tap",
            ActionJsonParser.parse("{\"a\":\"double_tap\",\"x\":100,\"y\":200,\"label\":\"Photo\"}", snapNormal) is AgentAction.DoubleTap
        )
        val rectGuide = ActionJsonParser.parse("{\"a\":\"guide\",\"shape\":\"rect\",\"x\":300,\"y\":400,\"w\":220,\"h\":90}", snapNormal) as? AgentAction.Guide
        check("parser_guide_rect", rectGuide?.shape == GuideShape.RECT && rectGuide.widthPx == 220 && rectGuide.heightPx == 90)
        val parsedType = ActionJsonParser.parse("```json\n{\"a\":\"type\",\"text\":\"hey bro\",\"submit\":false}\n```", snapNormal)
        check("parser_type", parsedType is AgentAction.TypeText && parsedType.text == "hey bro")
        val roundTrip = MiniJson.parseObject(MiniJson.stringify(MiniJson.obj("k" to "v\"1", "n" to 42, "ok" to true)))
        check("json_roundtrip", roundTrip["k"] == "v\"1" && (roundTrip["n"] as Number).toInt() == 42 && roundTrip["ok"] == true)

        // 8. End-to-end AgentLoopController tests
        val executed = mutableListOf<AgentAction>()
        val events = mutableListOf<AgentEvent>()
        var llmCalls = 0
        val queue = ArrayDeque<AgentAction>()
        val fakeEnv = object : ScreenEnvironment {
            override suspend fun captureSnapshot(includeScreenshot: Boolean): ScreenSnapshot = snapNormal
            override suspend fun executeAction(action: AgentAction, settings: SafetySettings): Boolean {
                executed.add(action)
                return true
            }
            override suspend fun requestConfirmation(action: AgentAction, decision: SafetyDecision): Boolean = true
            override fun emitEvent(event: AgentEvent) { events.add(event) }
        }
        val fakeLlm = object : AgentLlmClient {
            override suspend fun nextAction(config: ProviderConfig, command: String, snapshot: ScreenSnapshot, history: List<String>, includeScreenshot: Boolean): AgentAction {
                llmCalls++
                return queue.removeFirstOrNull() ?: AgentAction.Done()
            }
            override suspend fun testConnection(config: ProviderConfig) = throw UnsupportedOperationException()
            override suspend fun listModels(config: ProviderConfig): List<String> = emptyList()
        }
        val loop = AgentLoopController(fakeLlm, fakeEnv)
        val geminiCfg = ProviderConfig(ProviderId.GOOGLE_GEMINI, apiKey = "k")

        // 8a. Non-English ignored with 0 LLM calls
        loop.runCommand("WhatsApp kholo bhai", geminiCfg, settings)
        check("loop_ignore_hinglish", llmCalls == 0 && executed.isEmpty() && events.any { it is AgentEvent.Ignored })

        // 8b. Payment blocked with 0 LLM calls
        events.clear()
        loop.runCommand("open PhonePe and pay 500", geminiCfg, settings)
        check("loop_block_payment", llmCalls == 0 && executed.isEmpty() && events.any { it is AgentEvent.Blocked })

        // 8c. Compound WhatsApp flow executes OpenApp -> Tap -> TypeText -> Done
        queue.addAll(
            listOf(
                AgentAction.OpenApp("WhatsApp"),
                AgentAction.Tap(400, 700, "Alex", "com.whatsapp"),
                AgentAction.TypeText("hey bro", x = 400, y = 1900, submitAfter = false),
                AgentAction.Done()
            )
        )
        loop.runCommand("open WhatsApp and go to my friend chat and type \"hey bro\"", geminiCfg, settings)
        check("loop_compound_3_actions", executed.size == 3 && executed[0] is AgentAction.OpenApp && executed[1] is AgentAction.Tap && executed[2] is AgentAction.TypeText)

        // 8d. Skydive GUIDE mode converts Tap to visual Guide (never clicks!)
        executed.clear()
        events.clear()
        queue.add(AgentAction.Tap(400, 700, "Dark Mode"))
        loop.runCommand("show me where to enable dark mode and click it", geminiCfg, settings.copy(agentMode = AgentMode.GUIDE))
        check("loop_guide_no_click", executed.singleOrNull() is AgentAction.Guide)

        // 8e. Stuck-loop guard stops after 3 repeated identical actions
        executed.clear()
        events.clear()
        repeat(6) { queue.add(AgentAction.Tap(500, 500, "Spinner")) }
        loop.runCommand("open something and keep tapping spinner", geminiCfg, settings)
        check("loop_stuck_guard", executed.size == 2 && events.any { it is AgentEvent.Failed })

        // 9. Model capability filter & live listModels() tests (exclude image/video/audio/embed/guard)
        val rawCatalog = listOf(
            "gemini-2.5-flash", "gemini-2.5-pro", "imagen-3.0-generate-002",
            "veo-2.0-generate-001", "text-embedding-004", "whisper-large-v3",
            "dall-e-3", "gpt-image-1", "sora-2", "tts-1", "omni-moderation-latest",
            "llama-guard-3-8b", "deepseek/deepseek-r1", "Qwen/Qwen2.5-72B-Instruct",
            "gpt-4.1-mini", "claude-sonnet-4-5", "flux-schnell", "bge-large-en"
        )
        val kept = ModelCapabilityFilter.filterAndSort(rawCatalog)
        check("filter_keeps_gemini", kept.contains("gemini-2.5-flash") && kept.contains("gemini-2.5-pro"))
        check("filter_keeps_chat", kept.contains("gpt-4.1-mini") && kept.contains("claude-sonnet-4-5"))
        check("filter_drops_image", !kept.contains("imagen-3.0-generate-002") && !kept.contains("dall-e-3") && !kept.contains("gpt-image-1") && !kept.contains("flux-schnell"))
        check("filter_drops_video", !kept.contains("veo-2.0-generate-001") && !kept.contains("sora-2"))
        check("filter_drops_audio_embed", !kept.contains("whisper-large-v3") && !kept.contains("tts-1") && !kept.contains("text-embedding-004") && !kept.contains("bge-large-en"))
        check("filter_drops_guard_policy", !kept.contains("omni-moderation-latest") && !kept.contains("llama-guard-3-8b") && !kept.contains("deepseek/deepseek-r1") && !kept.contains("Qwen/Qwen2.5-72B-Instruct"))

        val listMockClient = MultiProviderClient(object : HttpTransport {
            override suspend fun execute(request: HttpRequest): HttpResponse {
                val body = when {
                    request.url.contains("generativelanguage.googleapis.com/v1beta/models") ->
                        """{"models":[{"name":"models/gemini-2.5-flash","supportedGenerationMethods":["generateContent"]},{"name":"models/imagen-3.0","supportedGenerationMethods":["predict"]},{"name":"models/text-embedding-004","supportedGenerationMethods":["embedContent"]}]}"""
                    request.url.contains("/api/tags") ->
                        """{"models":[{"name":"llama3.2:3b"},{"name":"qwen2.5:7b"},{"name":"nomic-embed-text:latest"}]}"""
                    else ->
                        """{"data":[{"id":"gpt-4.1-mini"},{"id":"gpt-4.1"},{"id":"gpt-image-1"},{"id":"whisper-1"},{"id":"deepseek-r1"}]}"""
                }
                return HttpResponse(200, body)
            }
        })
        val gemModels = listMockClient.listModels(ProviderConfig(ProviderId.GOOGLE_GEMINI, apiKey = "k"))
        check("list_gemini_exact", gemModels == listOf("gemini-2.5-flash"), "got $gemModels")
        val oaiModels = listMockClient.listModels(ProviderConfig(ProviderId.OPENAI, apiKey = "k"))
        check("list_openai_exact", oaiModels == listOf("gpt-4.1", "gpt-4.1-mini"), "got $oaiModels")
        val olModels = listMockClient.listModels(ProviderConfig(ProviderId.OLLAMA_LOCAL, baseUrl = "http://192.168.1.5:11434"))
        check("list_ollama_exact", olModels == listOf("llama3.2:3b"), "got $olModels")

        // 10. Network LAN check
        check("lan_private_ok", NetworkPolicyHelper.isPrivateOrLocalHost("http://192.168.0.5:11434"))
        check("lan_loopback_ok", NetworkPolicyHelper.isPrivateOrLocalHost("http://127.0.0.1:1234/v1"))
        check("public_not_private", !NetworkPolicyHelper.isPrivateOrLocalHost("http://api.openai.com/v1"))

        println("ALL $passed COMPREHENSIVE CORE + HTTP + AGENT-LOOP SELF-TESTS PASSED")
    }
}

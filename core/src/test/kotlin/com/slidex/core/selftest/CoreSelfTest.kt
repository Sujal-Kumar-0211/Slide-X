package com.slidex.core.selftest

import com.slidex.core.agent.AgentCycleCoordinator
import com.slidex.core.agent.AgentLoopController
import com.slidex.core.agent.ScreenEnvironment
import com.slidex.core.audio.WavEncoder
import com.slidex.core.fastpath.LocalCommandRouter
import com.slidex.core.json.MiniJson
import com.slidex.core.json.arr
import com.slidex.core.json.intOrNull
import com.slidex.core.json.obj
import com.slidex.core.language.CommandAddressSanitizer
import com.slidex.core.language.CommandLanguageGate
import com.slidex.core.model.AgentAction
import com.slidex.core.model.AgentCycleState
import com.slidex.core.model.AgentEvent
import com.slidex.core.model.ApiStyle
import com.slidex.core.model.ConnectionTestResult
import com.slidex.core.model.GlobalActionType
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
import com.slidex.core.providers.PromptBuilder
import com.slidex.core.providers.executeWithRetry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicInteger
import com.slidex.core.providers.ProviderPolicyGuard
import com.slidex.core.providers.ProviderRegistry
import com.slidex.core.safety.ConfirmationPromptFormatter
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

        // 1. Multilingual command gate: English, Hindi (Devanagari), and Hinglish allowed; unsupported scripts/languages blocked
        check("en_open", CommandLanguageGate.evaluate("open WhatsApp").allowed)
        check("en_compound", CommandLanguageGate.evaluate("open WhatsApp and go to my friend chat and type \"hey bro\"").allowed)
        check("en_quoted_foreign_ok", CommandLanguageGate.evaluate("type \"hola amigo\"").allowed)
        check("en_apostrophe_ok", CommandLanguageGate.evaluate("open friend's chat").allowed)
        check("en_stray_quote_safe", CommandLanguageGate.evaluate("open Chrome\"").allowed)
        check("en_double_tap", CommandLanguageGate.evaluate("double tap photo").allowed)
        check("en_type_natural_1", CommandLanguageGate.evaluate("type I am coming home").allowed)
        check("en_type_natural_2", CommandLanguageGate.evaluate("type happy birthday Mom").allowed)
        check("en_type_wa_msg", CommandLanguageGate.evaluate("type whatsapp mgs for me").allowed)
        check("en_dark_mode", CommandLanguageGate.evaluate("turn on dark mode").allowed)
        check("hi_devanagari_allow", CommandLanguageGate.evaluate("व्हाट्सएप खोलो").allowed)
        check("hi_devanagari_compound_allow", CommandLanguageGate.evaluate("यूट्यूब खोलो और गाना चलाओ").allowed)
        check("hi_devanagari_quoted_foreign_allow", CommandLanguageGate.evaluate("लिखो \"bonjour\"").allowed)
        check("hi_devanagari_single_word_allow", CommandLanguageGate.evaluate("नमस्ते").allowed)
        check("hi_mixed_hinglish_allow", CommandLanguageGate.evaluate("WhatsApp पर Rahul को hi भेजो।").allowed)
        check("hinglish_allow_1", CommandLanguageGate.evaluate("WhatsApp kholo aur message bhejo").allowed)
        check("hinglish_allow_2", CommandLanguageGate.evaluate("bhai mere dost ko message kar").allowed)
        check("hinglish_allow_3", CommandLanguageGate.evaluate("mera wifi on karo").allowed)
        check("hinglish_no_german_mein_collision", CommandLanguageGate.evaluate("settings mein jao").allowed)
        check("hinglish_no_french_pas_collision", CommandLanguageGate.evaluate("uske pas jao").allowed)
        check("hinglish_no_spanish_baja_collision", CommandLanguageGate.evaluate("gaana baja").allowed)
        check("hinglish_single_word_allow", CommandLanguageGate.evaluate("kholo").allowed)
        check("hinglish_single_namaste_allow", CommandLanguageGate.evaluate("namaste").allowed)
        check("lang_detect_en", CommandLanguageGate.evaluate("open Chrome").language == "en")
        check("lang_detect_hi", CommandLanguageGate.evaluate("वापस जाओ").language == "hi")
        check("lang_detect_hinglish", CommandLanguageGate.evaluate("neeche scroll karo").language == "hinglish")
        check("spanish_block", !CommandLanguageGate.evaluate("abre WhatsApp por favor").allowed)
        check("french_block", !CommandLanguageGate.evaluate("ouvre les parametres").allowed)
        check("german_block", !CommandLanguageGate.evaluate("oeffne whatsapp bitte").allowed)
        check("arabic_block", !CommandLanguageGate.evaluate("افتح واتساب").allowed)
        check("cjk_block", !CommandLanguageGate.evaluate("打开微信").allowed)
        check("gibberish_block", !CommandLanguageGate.evaluate("blorg zorp foo bar").allowed)
        check("single_spanish_block", !CommandLanguageGate.evaluate("hola").allowed)
        check("danda_only_block", !CommandLanguageGate.evaluate("।").allowed)
        check("empty_block", !CommandLanguageGate.evaluate("   ").allowed)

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
        check("vault_pkg_bitwarden", PaymentBlockPolicy.isBlockedPackage("com.x8bit.bitwarden"))
        check("vault_pkg_auth", PaymentBlockPolicy.isBlockedPackage("com.google.android.apps.authenticator2"))
        check(
            "tier0_vault_open_block",
            SafetyEvaluator.evaluateAction(AgentAction.OpenApp("Bitwarden"), snapNormal, settings).tier == SafetyTier.TIER_0_HARD_BLOCK
        )
        check("emergency_cmd_911", PaymentBlockPolicy.isBlockedCommand("call 911") != null)
        check("emergency_cmd_112", PaymentBlockPolicy.isBlockedCommand("dial 112") != null)
        check(
            "tier2_auth_type_confirm",
            SafetyEvaluator.evaluateAction(
                AgentAction.TypeText("secret123", 500, 900, targetLabel = "Password"),
                snapNormal.copy(hasSensitiveInput = true),
                settings
            ).tier == SafetyTier.TIER_2_CONFIRM
        )
        check(
            "tier2_permission_allow_confirm",
            SafetyEvaluator.evaluateAction(
                AgentAction.Tap(500, 1200, "Allow", "com.google.android.permissioncontroller"),
                snapNormal.copy(packageName = "com.google.android.permissioncontroller"),
                settings
            ).tier == SafetyTier.TIER_2_CONFIRM
        )
        check(
            "tier2_call_confirm",
            SafetyEvaluator.evaluateAction(AgentAction.Tap(500, 1000, "Call Mom"), snapNormal, settings).tier == SafetyTier.TIER_2_CONFIRM
        )
        check(
            "tier2_install_confirm",
            SafetyEvaluator.evaluateAction(AgentAction.Tap(500, 1400, "Install APK"), snapNormal, settings).tier == SafetyTier.TIER_2_CONFIRM
        )
        val ytSearchSnap = snapNormal.copy(
            packageName = "com.google.android.youtube",
            nodes = listOf(ScreenNode(1, "", "", "search_edit_text", "EditText", "com.google.android.youtube", RectBounds(100, 80, 900, 160), true, true, false, true, hint = "Search YouTube"))
        )
        check(
            "tier1_youtube_search_submit_not_blocked",
            SafetyEvaluator.evaluateAction(
                AgentAction.TypeText("techno Gamers", 500, 120, submitAfter = true, targetLabel = "Search YouTube"),
                ytSearchSnap,
                settings
            ).tier == SafetyTier.TIER_1_AUTO
        )
        check(
            "tier2_whatsapp_message_submit_guarded",
            SafetyEvaluator.evaluateAction(
                AgentAction.TypeText("hey bro", 400, 1900, submitAfter = true, targetLabel = "Message"),
                snapNormal,
                settings
            ).tier == SafetyTier.TIER_2_CONFIRM
        )
        check(
            "tier1_whatsapp_message_submit_allowed_when_toggle_off",
            SafetyEvaluator.evaluateAction(
                AgentAction.TypeText("hey bro", 400, 1900, submitAfter = true, targetLabel = "Message"),
                snapNormal,
                settings.copy(confirmSendMessage = false)
            ).tier == SafetyTier.TIER_1_AUTO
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
            "gemini-3.8-flash", "gpt-5.4-mini", "gpt-4.1-mini", "claude-haiku-5-5",
            "meta-models/muse-spark-open", "mistral-small-2506", "grok-4.3",
            "nvidia/nemotron-3.5-super-vl-120b-a12b", "gemma3:4b", "command-a-vision-07-2025"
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

        // 4b. EVERY provider's default and suggested models must be strictly vision-capable & non-retired
        for (spec in ProviderRegistry.all) {
            check("spec_vision_${spec.id.wireId}", spec.supportsVision, "${spec.id} supportsVision must be true")
            check(
                "spec_default_vision_${spec.id.wireId}",
                ModelCapabilityFilter.isVisionAgentCapable(spec.defaultModel, spec.id),
                "Default model ${spec.defaultModel} rejected for ${spec.id}"
            )
            for (m in spec.suggestedModels) {
                check(
                    "spec_suggested_vision_${spec.id.wireId}_$m",
                    ModelCapabilityFilter.isVisionAgentCapable(m, spec.id),
                    "Suggested model $m rejected for ${spec.id}"
                )
            }
        }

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
                    request.url.contains("api.perplexity.ai/v1/responses") ->
                        """{"output_text":"{\"a\":\"done\"}"}"""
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
                    val genCfg = payload.obj("generationConfig")
                    val level = genCfg?.obj("thinkingConfig")?.get("thinkingLevel")
                    check("gemini3_thinking_level_low", level == "low", "Expected thinkingLevel=low, got $level")
                    check("gemini3_omits_temperature", genCfg?.containsKey("temperature") == false, "Unexpected temperature in $genCfg")
                }
                ApiStyle.ANTHROPIC -> {
                    check("anthropic_header", req.headers["x-api-key"] == "test-key-123")
                    check("anthropic_ver", req.headers.containsKey("anthropic-version"))
                    val payload = MiniJson.parseObject(req.body!!)
                    check("anthropic_claude5_omits_temperature", !payload.containsKey("temperature"), "Unexpected temperature in ${req.body}")
                    check("anthropic_claude5_max_tokens_1024", payload.intOrNull("max_tokens") == 1024, "Expected max_tokens=1024 in ${req.body}")
                }
                ApiStyle.PERPLEXITY_RESPONSES -> {
                    check("perplexity_responses_url", req.url == "https://api.perplexity.ai/v1/responses", "got ${req.url}")
                    val payload = MiniJson.parseObject(req.body!!)
                    check("perplexity_instructions_field", payload.containsKey("instructions"), "got ${req.body}")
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

        // Verify vision image payloads for Cohere V2, Replicate, and OpenAI GPT-5.4 reasoning params
        var lastVisionReq: HttpRequest? = null
        val visionCaptureClient = MultiProviderClient(object : HttpTransport {
            override suspend fun execute(request: HttpRequest): HttpResponse {
                lastVisionReq = request
                val body = when {
                    request.url.contains("api.cohere.com") -> """{"message":{"content":[{"type":"text","text":"{\"a\":\"done\"}"}]}}"""
                    request.url.contains("api.perplexity.ai/v1/responses") -> """{"output":[{"type":"message","content":[{"type":"output_text","text":"{\"a\":\"done\"}"}]}]}"""
                    request.url.contains("api.replicate.com") -> """{"output":["{\"a\":\"done\"}"]}"""
                    else -> """{"choices":[{"message":{"content":"{\"a\":\"done\"}"}}]}"""
                }
                return HttpResponse(200, body)
            }
        })
        val shotSnap = snapNormal.copy(screenshotJpegBase64 = "ZmFrZV9qcGVn", isTreeSparse = true)
        visionCaptureClient.nextAction(ProviderConfig(ProviderId.COHERE, apiKey = "k", model = "command-a-vision-07-2025"), "tap send", shotSnap, emptyList(), true)
        check("cohere_sends_image", lastVisionReq!!.body!!.contains("\"type\":\"image_url\""), lastVisionReq!!.body!!)
        visionCaptureClient.nextAction(ProviderConfig(ProviderId.PERPLEXITY, apiKey = "k", model = "openai/gpt-6-luna"), "tap send", shotSnap, emptyList(), true)
        check("perplexity_sends_input_image", lastVisionReq!!.url == "https://api.perplexity.ai/v1/responses" && lastVisionReq!!.body!!.contains("\"type\":\"input_image\"") && lastVisionReq!!.body!!.contains("\"image_url\":\"data:image/jpeg;base64,"), lastVisionReq!!.body!!)
        visionCaptureClient.nextAction(ProviderConfig(ProviderId.REPLICATE, apiKey = "k", model = "google/gemini-3.5-flash"), "tap send", shotSnap, emptyList(), true)
        val repGemInput = MiniJson.parseObject(lastVisionReq!!.body!!).obj("input")
        check("replicate_gemini_schema", repGemInput?.containsKey("system_instruction") == true && repGemInput.intOrNull("max_output_tokens") == 1024 && repGemInput["thinking_level"] == "none" && !repGemInput.containsKey("temperature") && lastVisionReq!!.body!!.contains("\"images\":[\"data:image/jpeg;base64,"), lastVisionReq!!.body!!)
        visionCaptureClient.nextAction(ProviderConfig(ProviderId.REPLICATE, apiKey = "k", model = "anthropic/claude-sonnet-5"), "tap send", shotSnap, emptyList(), true)
        val repClaInput = MiniJson.parseObject(lastVisionReq!!.body!!).obj("input")
        check("replicate_claude_schema", repClaInput?.containsKey("system_prompt") == true && repClaInput.intOrNull("max_tokens") == 1024 && repClaInput["effort"] == "low" && !repClaInput.containsKey("temperature") && lastVisionReq!!.body!!.contains("\"image\":\"data:image/jpeg;base64,"), lastVisionReq!!.body!!)
        visionCaptureClient.nextAction(ProviderConfig(ProviderId.GOOGLE_GEMINI, apiKey = "k", model = "models/gemini-3.8-flash"), "tap send", shotSnap, emptyList(), true)
        check("gemini_strips_models_prefix", !lastVisionReq!!.url.contains("/models/models/"), lastVisionReq!!.url)
        visionCaptureClient.nextAction(ProviderConfig(ProviderId.OPENAI, apiKey = "k", model = "gpt-5.4-mini"), "tap send", shotSnap, emptyList(), true)
        check("openai_gpt54_max_completion_tokens", lastVisionReq!!.body!!.contains("\"max_completion_tokens\":1024") && !lastVisionReq!!.body!!.contains("\"temperature\""), lastVisionReq!!.body!!)
        visionCaptureClient.nextAction(ProviderConfig(ProviderId.AZURE_FOUNDRY, apiKey = "k", baseUrl = "https://demo.openai.azure.com", model = "gpt-5.4-mini"), "tap send", shotSnap, emptyList(), true)
        check("azure_gpt54_max_completion_tokens", lastVisionReq!!.body!!.contains("\"max_completion_tokens\":1024") && !lastVisionReq!!.body!!.contains("\"temperature\""), lastVisionReq!!.body!!)

        // Verify Gemini 2.5 Pro gets adequate token budget and skips thought parts (legacy compat)
        var geminiProReq: HttpRequest? = null
        val geminiProClient = MultiProviderClient(object : HttpTransport {
            override suspend fun execute(request: HttpRequest): HttpResponse {
                geminiProReq = request
                val body = """{"candidates":[{"content":{"parts":[{"thought":true,"text":"thinking about screen..."},{"text":"{\"a\":\"type\",\"text\":\"hello bro\"}"}]}}]}"""
                return HttpResponse(200, body)
            }
        })
        val proAction = geminiProClient.nextAction(
            ProviderConfig(ProviderId.GOOGLE_GEMINI, apiKey = "k", model = "gemini-2.5-pro"),
            "type whatsapp message for me",
            snapNormal,
            emptyList(),
            false
        )
        val proGen = MiniJson.parseObject(geminiProReq!!.body!!).obj("generationConfig")
        check("gemini_pro_max_tokens", (proGen?.intOrNull("maxOutputTokens") ?: 0) >= 1024, "got $proGen")
        check("gemini_pro_thinking_budget", proGen?.obj("thinkingConfig")?.intOrNull("thinkingBudget") == 128, "got $proGen")
        check("gemini_pro_skips_thought_part", proAction is AgentAction.TypeText && proAction.text == "hello bro", "got $proAction")

        // 6. Local fast-path router (single autonomous mode + meta typing routed to LLM)
        check("fp_back", LocalCommandRouter.tryRoute("go back", snapNormal) == AgentAction.Global(GlobalActionType.BACK))
        check("fp_stop", LocalCommandRouter.tryRoute("stop", snapNormal) is AgentAction.Done)
        check("fp_open", LocalCommandRouter.tryRoute("open WhatsApp", snapNormal) == AgentAction.OpenApp("WhatsApp"))
        check("fp_tap_node", LocalCommandRouter.tryRoute("tap Send", snapNormal) is AgentAction.Tap)
        check("fp_double_tap", LocalCommandRouter.tryRoute("double tap Send", snapNormal) is AgentAction.DoubleTap)
        check("fp_long_press", LocalCommandRouter.tryRoute("long press Send", snapNormal) is AgentAction.LongPress)
        check("fp_type_quoted", (LocalCommandRouter.tryRoute("type \"hey bro\"", snapNormal) as? AgentAction.TypeText)?.text == "hey bro")
        check("fp_type_quoted_meta_literal", (LocalCommandRouter.tryRoute("type \"whatsapp message for me\"", snapNormal) as? AgentAction.TypeText)?.text == "whatsapp message for me")
        check("fp_type_meta_wa_to_llm", LocalCommandRouter.tryRoute("type whatsapp mgs for me", snapNormal) == null)
        check("fp_type_in_wa_to_llm", LocalCommandRouter.tryRoute("type hello in WhatsApp", snapNormal) == null)
        check("fp_type_on_yt_to_llm", LocalCommandRouter.tryRoute("type funny cats on YouTube", snapNormal) == null)
        check("fp_type_submit", (LocalCommandRouter.tryRoute("type \"hey\" and press enter", snapNormal) as? AgentAction.TypeText)?.submitAfter == true)
        check("fp_clear", (LocalCommandRouter.tryRoute("clear text", snapNormal) as? AgentAction.TypeText)?.clearFirst == true)
        check("fp_compound_to_llm", LocalCommandRouter.tryRoute("open WhatsApp and type hey bro", snapNormal) == null)

        // 7. ActionJsonParser (double_tap + type + markdown fence + guide rejected as unknown in single-mode)
        check(
            "parser_double_tap",
            ActionJsonParser.parse("{\"a\":\"double_tap\",\"x\":100,\"y\":200,\"label\":\"Photo\"}", snapNormal) is AgentAction.DoubleTap
        )
        check(
            "parser_guide_removed",
            ActionJsonParser.parse("{\"a\":\"guide\",\"shape\":\"rect\",\"x\":300,\"y\":400}", snapNormal) is AgentAction.Ignore
        )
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

        // 8a. Unsupported language ignored with 0 LLM calls; Hindi & Hinglish pass through to LLM loop
        loop.runCommand("abre WhatsApp por favor", geminiCfg, settings)
        check("loop_ignore_unsupported_spanish", llmCalls == 0 && executed.isEmpty() && events.any { it is AgentEvent.Ignored })

        events.clear()
        executed.clear()
        llmCalls = 0
        queue.clear()
        queue.addAll(listOf(AgentAction.OpenApp("WhatsApp"), AgentAction.Done()))
        loop.runCommand("WhatsApp kholo aur Rahul ko message bhejo", geminiCfg, settings)
        check("loop_allows_hinglish_compound", llmCalls >= 1 && executed.any { it is AgentAction.OpenApp }, "llm=$llmCalls exec=$executed events=$events")

        events.clear()
        executed.clear()
        llmCalls = 0
        queue.clear()
        queue.addAll(listOf(AgentAction.OpenApp("व्हाट्सएप"), AgentAction.Done()))
        loop.runCommand("व्हाट्सएप खोलो और राहुल को मैसेज भेजो", geminiCfg, settings)
        check("loop_allows_hindi_compound", llmCalls >= 1 && executed.any { it is AgentAction.OpenApp }, "llm=$llmCalls exec=$executed events=$events")
        executed.clear()
        llmCalls = 0
        queue.clear()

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

        // 8d. Always runs autonomously (single mode — no guide coercion!)
        executed.clear()
        events.clear()
        queue.add(AgentAction.Tap(400, 700, "Dark Mode"))
        loop.runCommand("enable dark mode please", geminiCfg, settings)
        check("loop_always_autonomous_tap", executed.singleOrNull() is AgentAction.Tap)

        // 8e. Fast-path TypeText failing (no focused field) falls through to LLM loop cleanly
        var failFirstType = true
        val fallbackEnv = object : ScreenEnvironment {
            override suspend fun captureSnapshot(includeScreenshot: Boolean): ScreenSnapshot = snapNormal
            override suspend fun executeAction(action: AgentAction, settings: SafetySettings): Boolean {
                if (action is AgentAction.TypeText && failFirstType) {
                    failFirstType = false
                    return false
                }
                executed.add(action)
                return true
            }
            override suspend fun requestConfirmation(action: AgentAction, decision: SafetyDecision): Boolean = true
            override fun emitEvent(event: AgentEvent) { events.add(event) }
        }
        executed.clear()
        events.clear()
        llmCalls = 0
        queue.clear()
        queue.addAll(listOf(AgentAction.Tap(400, 1900, "Message"), AgentAction.TypeText("hello"), AgentAction.Done()))
        AgentLoopController(fakeLlm, fallbackEnv).runCommand("type hello", geminiCfg, settings)
        check("loop_type_fallthrough_to_llm", llmCalls >= 2 && executed.size == 2 && executed[0] is AgentAction.Tap && executed[1] is AgentAction.TypeText)

        // 8f. Invalid model output emits Failed (provider-aware hint, never silently swallowed!)
        events.clear()
        queue.clear()
        queue.add(AgentAction.Ignore("invalid_model_output"))
        loop.runCommand("type whatsapp mgs for me", geminiCfg, settings)
        val geminiErr = events.filterIsInstance<AgentEvent.Failed>().lastOrNull()?.error.orEmpty()
        check("loop_invalid_output_emits_failed", geminiErr.contains("gemini-3.8-flash"), "got $geminiErr")

        events.clear()
        queue.clear()
        queue.add(AgentAction.Ignore("invalid_model_output"))
        loop.runCommand("type whatsapp mgs for me", ProviderConfig(ProviderId.OPENAI, apiKey = "k", model = "gpt-5.4-mini"), settings)
        val oaiErr = events.filterIsInstance<AgentEvent.Failed>().lastOrNull()?.error.orEmpty()
        check("loop_invalid_output_provider_aware", oaiErr.isNotEmpty() && !oaiErr.contains("gemini-3.8-flash"), "got $oaiErr")

        // 8g. Sensitive/private screen blocks screenshot capture AND vault package blocks LLM call completely
        var requestedScreenshot = false
        var sensitiveLlmCalls = 0
        val sensitiveEnv = object : ScreenEnvironment {
            override suspend fun captureSnapshot(includeScreenshot: Boolean): ScreenSnapshot {
                if (includeScreenshot) requestedScreenshot = true
                return ScreenSnapshot("com.example.app", "", 1080, 2400, emptyList(), isTreeSparse = true, hasSensitiveInput = true)
            }
            override suspend fun executeAction(action: AgentAction, settings: SafetySettings): Boolean = true
            override suspend fun requestConfirmation(action: AgentAction, decision: SafetyDecision): Boolean = true
            override fun emitEvent(event: AgentEvent) { events.add(event) }
        }
        val sensitiveLlm = object : AgentLlmClient {
            override suspend fun nextAction(config: ProviderConfig, command: String, snapshot: ScreenSnapshot, history: List<String>, includeScreenshot: Boolean): AgentAction {
                sensitiveLlmCalls++
                return AgentAction.Done()
            }
            override suspend fun testConnection(config: ProviderConfig) = throw UnsupportedOperationException()
            override suspend fun listModels(config: ProviderConfig): List<String> = emptyList()
        }
        events.clear()
        AgentLoopController(sensitiveLlm, sensitiveEnv).runCommand("open settings and check status", geminiCfg, settings)
        check("privacy_blocks_sensitive_screenshot", !requestedScreenshot && sensitiveLlmCalls == 1)

        var vaultLlmCalls = 0
        val vaultEnv = object : ScreenEnvironment {
            override suspend fun captureSnapshot(includeScreenshot: Boolean): ScreenSnapshot =
                ScreenSnapshot("com.x8bit.bitwarden", "", 1080, 2400, emptyList(), isTreeSparse = true)
            override suspend fun executeAction(action: AgentAction, settings: SafetySettings): Boolean = true
            override suspend fun requestConfirmation(action: AgentAction, decision: SafetyDecision): Boolean = true
            override fun emitEvent(event: AgentEvent) { events.add(event) }
        }
        val vaultLlm = object : AgentLlmClient {
            override suspend fun nextAction(config: ProviderConfig, command: String, snapshot: ScreenSnapshot, history: List<String>, includeScreenshot: Boolean): AgentAction {
                vaultLlmCalls++
                return AgentAction.Done()
            }
            override suspend fun testConnection(config: ProviderConfig) = throw UnsupportedOperationException()
            override suspend fun listModels(config: ProviderConfig): List<String> = emptyList()
        }
        events.clear()
        AgentLoopController(vaultLlm, vaultEnv).runCommand("read screen", geminiCfg, settings)
        check("privacy_vault_blocks_before_llm", vaultLlmCalls == 0 && events.any { it is AgentEvent.Blocked })

        // 8h. HTTP error messages redact API keys and Bearer tokens
        val secretKey = "sk-test-secret-value-1234567890"
        val errorClient = MultiProviderClient(object : HttpTransport {
            override suspend fun execute(request: HttpRequest): HttpResponse =
                HttpResponse(401, """{"error":"Bad token Bearer $secretKey"}""")
        })
        val errRes = errorClient.testConnection(ProviderConfig(ProviderId.OPENAI, apiKey = secretKey, model = "gpt-4.1-mini"))
        check("error_redacts_api_key", !errRes.ok && !errRes.message.contains(secretKey) && errRes.message.contains("[REDACTED]"), errRes.message)

        // 8i. Stuck-loop guard stops after 3 repeated identical actions
        executed.clear()
        events.clear()
        repeat(6) { queue.add(AgentAction.Tap(500, 500, "Spinner")) }
        loop.runCommand("open something and keep tapping spinner", geminiCfg, settings)
        check("loop_stuck_guard", executed.size == 2 && events.any { it is AgentEvent.Failed })

        // 9. Strict vision-only model capability filter & live listModels() tests
        val rawCatalog = listOf(
            "gemini-3.8-flash", "gemini-3.5-flash-lite", "gemini-3.1-pro-preview",
            "gemini-2.5-flash", "gemini-2.0-flash", "gemini-3.8-flash-tts", "gemini-3.1-flash-image",
            "imagen-3.0-generate-002", "veo-2.0-generate-001", "text-embedding-004", "whisper-large-v3",
            "dall-e-3", "gpt-image-1", "sora-2", "tts-1", "omni-moderation-latest",
            "llama-guard-3-8b", "deepseek/deepseek-r1", "Qwen/Qwen2.5-72B-Instruct",
            "gpt-5.4-mini", "gpt-4.1-mini", "gpt-4.1-nano", "gpt-5-mini", "o3-mini", "gpt-4o-mini",
            "claude-haiku-5-5", "claude-sonnet-5-6", "claude-opus-4-1", "claude-sonnet-4-5",
            "llama-3.3-70b-versatile", "llama-3.1-8b-instant", "gemma2-9b-it", "gemma3:1b", "gemma3:4b",
            "mistral:7b", "phi4-mini", "command-a-03-2025", "command-a-vision-07-2025",
            "grok-3-mini", "grok-4.3", "grok-imagine-image-pro", "sonar-pro",
            "nvidia/nemotron-3.5-parse", "nvidia/nemotron-3.5-embed-8b", "nvidia/nemotron-3.5-super-vl-120b-a12b",
            "flux-schnell", "bge-large-en"
        )
        val kept = ModelCapabilityFilter.filterAndSort(rawCatalog)
        check("filter_keeps_gemini3", kept.contains("gemini-3.8-flash") && kept.contains("gemini-3.5-flash-lite") && kept.contains("gemini-3.1-pro-preview"))
        check("filter_keeps_vision_chat", kept.contains("gpt-5.4-mini") && kept.contains("gpt-4.1-mini") && kept.contains("claude-haiku-5-5") && kept.contains("claude-sonnet-5-6") && kept.contains("gemma3:4b") && kept.contains("command-a-vision-07-2025") && kept.contains("grok-4.3") && kept.contains("nvidia/nemotron-3.5-super-vl-120b-a12b"))
        check("filter_drops_text_only", !kept.contains("llama-3.3-70b-versatile") && !kept.contains("llama-3.1-8b-instant") && !kept.contains("gemma2-9b-it") && !kept.contains("gemma3:1b") && !kept.contains("o3-mini") && !kept.contains("mistral:7b") && !kept.contains("phi4-mini") && !kept.contains("command-a-03-2025") && !kept.contains("sonar-pro"))
        check("filter_drops_retired", !kept.contains("gemini-2.5-flash") && !kept.contains("gemini-2.0-flash") && !kept.contains("gpt-4.1-nano") && !kept.contains("gpt-5-mini") && !kept.contains("gpt-4o-mini") && !kept.contains("claude-opus-4-1") && !kept.contains("claude-sonnet-4-5") && !kept.contains("grok-3-mini"))
        check("filter_drops_image", !kept.contains("imagen-3.0-generate-002") && !kept.contains("dall-e-3") && !kept.contains("gpt-image-1") && !kept.contains("flux-schnell") && !kept.contains("gemini-3.1-flash-image") && !kept.contains("grok-imagine-image-pro"))
        check("filter_drops_video", !kept.contains("veo-2.0-generate-001") && !kept.contains("sora-2"))
        check("filter_drops_audio_embed_parse", !kept.contains("whisper-large-v3") && !kept.contains("tts-1") && !kept.contains("gemini-3.8-flash-tts") && !kept.contains("text-embedding-004") && !kept.contains("bge-large-en") && !kept.contains("nvidia/nemotron-3.5-parse") && !kept.contains("nvidia/nemotron-3.5-embed-8b"))
        check("filter_drops_guard_policy", !kept.contains("omni-moderation-latest") && !kept.contains("llama-guard-3-8b") && !kept.contains("deepseek/deepseek-r1") && !kept.contains("Qwen/Qwen2.5-72B-Instruct"))
        check("groq_drops_retired_llama4", !ModelCapabilityFilter.isVisionAgentCapable("meta-llama/llama-4-scout-17b-16e-instruct", ProviderId.GROQ))
        check("together_keeps_llama4", ModelCapabilityFilter.isVisionAgentCapable("meta-llama/Llama-4-Scout-17B-16E-Instruct", ProviderId.TOGETHER))
        check("mistral_drops_pixtral", !ModelCapabilityFilter.isVisionAgentCapable("pixtral-12b-2409", ProviderId.MISTRAL))

        val listMockClient = MultiProviderClient(object : HttpTransport {
            override suspend fun execute(request: HttpRequest): HttpResponse {
                val body = when {
                    request.url.contains("generativelanguage.googleapis.com/v1beta/models") ->
                        """{"models":[{"name":"models/gemini-3.8-flash","supportedGenerationMethods":["generateContent"]},{"name":"models/gemini-2.5-flash","supportedGenerationMethods":["generateContent"]},{"name":"models/gemini-3.8-flash-tts","supportedGenerationMethods":["generateContent"]},{"name":"models/imagen-3.0","supportedGenerationMethods":["predict"]},{"name":"models/text-embedding-004","supportedGenerationMethods":["embedContent"]}]}"""
                    request.url.contains("openrouter.ai/api/v1/models") ->
                        """{"data":[{"id":"brandnew/vision-agent-1","architecture":{"input_modalities":["text","image"],"output_modalities":["text"]}},{"id":"brandnew/text-only-70b","architecture":{"input_modalities":["text"],"output_modalities":["text"]}},{"id":"brandnew/image-gen","architecture":{"input_modalities":["text","image"],"output_modalities":["image"]}},{"id":"deepseek/deepseek-vl","architecture":{"input_modalities":["text","image"],"output_modalities":["text"]}}]}"""
                    request.url.contains("api.mistral.ai/v1/models") ->
                        """{"data":[{"id":"mistral-future-vision","capabilities":{"vision":true}},{"id":"mistral-text-only","capabilities":{"vision":false}}]}"""
                    request.url.contains("/api/tags") ->
                        """{"models":[{"name":"gemma3:4b"},{"name":"custom-vlm:latest"},{"name":"llama3.2:3b"},{"name":"qwen2.5:7b"},{"name":"nomic-embed-text:latest"}]}"""
                    request.url.contains("/api/show") -> {
                        val requested = MiniJson.parseObject(request.body.orEmpty())["model"]?.toString()
                        if (requested == "gemma3:4b" || requested == "custom-vlm:latest") {
                            """{"capabilities":["completion","vision"]}"""
                        } else {
                            """{"capabilities":["completion"]}"""
                        }
                    }
                    else ->
                        """{"data":[{"id":"gpt-5.4-mini"},{"id":"gpt-4.1"},{"id":"gpt-4.1-mini"},{"id":"o3-mini"},{"id":"gpt-4.1-nano"},{"id":"gpt-image-1"},{"id":"whisper-1"},{"id":"deepseek-r1"}]}"""
                }
                return HttpResponse(200, body)
            }
        })
        val gemModels = listMockClient.listModels(ProviderConfig(ProviderId.GOOGLE_GEMINI, apiKey = "k"))
        check("list_gemini_exact", gemModels == listOf("gemini-3.8-flash"), "got $gemModels")
        val orModels = listMockClient.listModels(ProviderConfig(ProviderId.OPENROUTER, apiKey = "k"))
        check("list_openrouter_modalities", orModels == listOf("brandnew/vision-agent-1"), "got $orModels")
        val mistralModels = listMockClient.listModels(ProviderConfig(ProviderId.MISTRAL, apiKey = "k"))
        check("list_mistral_capabilities", mistralModels == listOf("mistral-future-vision"), "got $mistralModels")
        val oaiModels = listMockClient.listModels(ProviderConfig(ProviderId.OPENAI, apiKey = "k"))
        check("list_openai_exact", oaiModels == listOf("gpt-4.1", "gpt-4.1-mini", "gpt-5.4-mini"), "got $oaiModels")
        val olModels = listMockClient.listModels(ProviderConfig(ProviderId.OLLAMA_LOCAL, baseUrl = "http://192.168.1.5:11434"))
        check("list_ollama_show_vision", olModels == listOf("custom-vlm:latest", "gemma3:4b"), "got $olModels")

        // 10. Network LAN check
        check("lan_private_ok", NetworkPolicyHelper.isPrivateOrLocalHost("http://192.168.0.5:11434"))
        check("lan_loopback_ok", NetworkPolicyHelper.isPrivateOrLocalHost("http://127.0.0.1:1234/v1"))
        check("public_not_private", !NetworkPolicyHelper.isPrivateOrLocalHost("http://api.openai.com/v1"))

        // 11. Full-app audit regression tests
        var cancelAttempts = 0
        var cancelRethrown = false
        val cancelTransport = object : HttpTransport {
            override suspend fun execute(request: HttpRequest): HttpResponse {
                cancelAttempts++
                throw CancellationException("stopped by user")
            }
        }
        try {
            cancelTransport.executeWithRetry(HttpRequest(url = "https://api.openai.com/v1/models", method = "GET"), maxRetries = 3)
        } catch (_: CancellationException) {
            cancelRethrown = true
        }
        check("retry_rethrows_cancellation_immediately", cancelRethrown && cancelAttempts == 1, "rethrown=$cancelRethrown attempts=$cancelAttempts")

        check("en_gate_allows_do_it", CommandLanguageGate.evaluate("do it").allowed)
        check("en_gate_allows_new_tab", CommandLanguageGate.evaluate("open new tab").allowed)
        check("en_gate_allows_come_back", CommandLanguageGate.evaluate("come back").allowed)
        check("en_gate_allows_it_was_sent", CommandLanguageGate.evaluate("it was sent").allowed)
        check("lang_gate_allows_hinglish_khol_do", CommandLanguageGate.evaluate("whatsapp khol do").allowed)
        check("lang_gate_allows_hinglish_tab_kholo", CommandLanguageGate.evaluate("tab kholo").allowed)
        check("lang_gate_allows_hinglish_ek_do_teen", CommandLanguageGate.evaluate("ek do teen").allowed)

        check("fp_quoted_with_and", (LocalCommandRouter.tryRoute("type \"bread and butter\"", snapNormal) as? AgentAction.TypeText)?.text == "bread and butter")
        check("fp_rejects_two_quoted_compound", LocalCommandRouter.tryRoute("type \"hello\" and tap \"send\"", snapNormal) == null)
        check("fp_tap_empty_button_no_random_match", LocalCommandRouter.tryRoute("tap button", snapNormal) == null)
        val siliconSnap = snapNormal.copy(nodes = listOf(ScreenNode(1, "Sil", "", "", "TextView", "com.example", RectBounds(10, 10, 100, 60), clickable = true, editable = false, scrollable = false, focused = false)))
        check("fp_does_not_corrupt_silicon_suffix", LocalCommandRouter.tryRoute("tap silicon", siliconSnap) == null)

        check("saved_future_openrouter_vision_preserved", !ModelCapabilityFilter.isExplicitlyDisallowedOrTextOnly("newlab/vision-ultra-2027", ProviderId.OPENROUTER))
        check("saved_retired_or_text_still_upgraded", ModelCapabilityFilter.isExplicitlyDisallowedOrTextOnly("gemini-2.5-flash", ProviderId.GOOGLE_GEMINI) && ModelCapabilityFilter.isExplicitlyDisallowedOrTextOnly("llama-3.3-70b-versatile", ProviderId.GROQ) && ModelCapabilityFilter.isExplicitlyDisallowedOrTextOnly("deepseek/deepseek-r1", ProviderId.OPENROUTER))

        check("upi_pkg_blocks_real_upi", PaymentBlockPolicy.isBlockedPackage("in.org.npci.upiapp") && PaymentBlockPolicy.isBlockedPackage("com.bank.upi"))
        check("upi_pkg_no_false_positive", !PaymentBlockPolicy.isBlockedPackage("com.example.stupid") && !PaymentBlockPolicy.isBlockedPackage("com.example.groupie"))

        // 12. Second-pass audit regression tests
        check("lan_ipv6_loopback_ok", NetworkPolicyHelper.isPrivateOrLocalHost("http://[::1]:11434"))
        check("lan_ipv6_full_loopback_ok", NetworkPolicyHelper.isPrivateOrLocalHost("http://[0:0:0:0:0:0:0:1]:11434"))
        val ftpGuard = ProviderPolicyGuard.validate(
            ProviderRegistry.get(ProviderId.LOCAL_OPENAI_COMPAT),
            ProviderConfig(ProviderId.LOCAL_OPENAI_COMPAT, baseUrl = "ftp://127.0.0.1/v1", model = "gemma-3-4b-it"),
            "ftp://127.0.0.1/v1/chat/completions",
            "gemma-3-4b-it"
        )
        check("policy_guard_rejects_ftp_scheme", !ftpGuard.allowed, ftpGuard.reason)

        val bedrockSpec = ProviderRegistry.get(ProviderId.AWS_BEDROCK)
        val bedrockClient = MultiProviderClient(object : HttpTransport {
            override suspend fun execute(request: HttpRequest): HttpResponse = HttpResponse(200, "{}")
        })
        val bedrockRegionalUrl = bedrockClient.resolveEndpointUrl(
            bedrockSpec,
            ProviderConfig(ProviderId.AWS_BEDROCK, apiKey = "k", baseUrl = "https://bedrock-runtime.us-east-1.amazonaws.com", model = "m", region = "ap-south-1"),
            "m"
        )
        check("bedrock_region_overrides_default_regional_base", bedrockRegionalUrl == "https://bedrock-runtime.ap-south-1.amazonaws.com/model/m/converse", bedrockRegionalUrl)
        val bedrockCustomUrl = bedrockClient.resolveEndpointUrl(
            bedrockSpec,
            ProviderConfig(ProviderId.AWS_BEDROCK, apiKey = "k", baseUrl = "https://my-proxy.amazonaws.com", model = "m", region = "ap-south-1"),
            "m"
        )
        check("bedrock_preserves_custom_non_regional_base", bedrockCustomUrl == "https://my-proxy.amazonaws.com/model/m/converse", bedrockCustomUrl)

        val anthBlockClient = MultiProviderClient(object : HttpTransport {
            override suspend fun execute(request: HttpRequest): HttpResponse {
                return HttpResponse(200, """{"content":[{"type":"thinking","text":"secret thought"},{"type":"text","text":"{\"a\":\"done\"}"}]}""")
            }
        })
        val anthropicParsed = anthBlockClient.testConnection(ProviderConfig(ProviderId.ANTHROPIC, apiKey = "k", model = "claude-haiku-5-5")).message
        check("anthropic_skips_non_text_blocks", !anthropicParsed.contains("secret thought") && anthropicParsed.contains("done"), anthropicParsed)

        val authConfirmSettings = SafetySettings(confirmSensitiveAuth = true)
        listOf("Sign in with Google", "Log in now", "Tap Login", "Enter verification code", "Enter passcode", "Enter PIN").forEach { lbl ->
            val d = SafetyEvaluator.evaluateAction(AgentAction.Tap(100, 100, lbl, "com.example.app"), snapNormal, authConfirmSettings)
            check("safety_auth_confirms_$lbl", d.tier == SafetyTier.TIER_2_CONFIRM, "got ${d.tier}")
        }
        listOf("Pin chat", "Pinterest", "Spinning wheel").forEach { lbl ->
            val d = SafetyEvaluator.evaluateAction(AgentAction.Tap(100, 100, lbl, "com.example.app"), snapNormal, authConfirmSettings)
            check("safety_auth_no_fp_$lbl", d.tier == SafetyTier.TIER_1_AUTO, "got ${d.tier}")
        }

        // Vision re-snapshot switches to vault app -> LLM must NEVER be called
        val sparseSnap = ScreenSnapshot("com.example.app", "", 1080, 2400, emptyList(), isTreeSparse = true)
        val resnapVaultSnap = ScreenSnapshot("com.x8bit.bitwarden", "", 1080, 2400, emptyList(), screenshotJpegBase64 = "ZmFrZQ==", isTreeSparse = true)
        var resnapVaultShotCalls = 0
        var resnapVaultLlmCalls = 0
        val resnapVaultEvents = mutableListOf<AgentEvent>()
        AgentLoopController(
            llmClient = object : AgentLlmClient {
                override suspend fun nextAction(config: ProviderConfig, command: String, snapshot: ScreenSnapshot, history: List<String>, includeScreenshot: Boolean): AgentAction {
                    resnapVaultLlmCalls++
                    return AgentAction.Done()
                }
                override suspend fun testConnection(config: ProviderConfig): ConnectionTestResult = ConnectionTestResult(true, 1L, "ok", config.model)
                override suspend fun listModels(config: ProviderConfig): List<String> = emptyList()
            },
            environment = object : ScreenEnvironment {
                override suspend fun captureSnapshot(includeScreenshot: Boolean): ScreenSnapshot? {
                    if (includeScreenshot) {
                        resnapVaultShotCalls++
                        return resnapVaultSnap
                    }
                    return sparseSnap
                }
                override suspend fun executeAction(action: AgentAction, settings: SafetySettings): Boolean = true
                override suspend fun requestConfirmation(action: AgentAction, decision: SafetyDecision): Boolean = false
                override fun emitEvent(event: AgentEvent) { resnapVaultEvents.add(event) }
            }
        ).runCommand("tap continue", ProviderConfig(ProviderId.GOOGLE_GEMINI, apiKey = "k"), SafetySettings(visionFallbackEnabled = true))
        check("loop_blocks_resnapshot_vault", resnapVaultShotCalls == 1 && resnapVaultLlmCalls == 0 && resnapVaultEvents.any { it is AgentEvent.Blocked }, "shot=$resnapVaultShotCalls llm=$resnapVaultLlmCalls events=$resnapVaultEvents")

        // Vision re-snapshot reveals sensitive field -> screenshot stripped before LLM call
        val sensitiveShotSnap = ScreenSnapshot("com.example.app", "", 1080, 2400, emptyList(), screenshotJpegBase64 = "ZmFrZQ==", isTreeSparse = true, hasSensitiveInput = true)
        var sawIncludeShot = true
        var sawShotPayload: String? = "nonnull"
        AgentLoopController(
            llmClient = object : AgentLlmClient {
                override suspend fun nextAction(config: ProviderConfig, command: String, snapshot: ScreenSnapshot, history: List<String>, includeScreenshot: Boolean): AgentAction {
                    sawIncludeShot = includeScreenshot
                    sawShotPayload = snapshot.screenshotJpegBase64
                    return AgentAction.Done()
                }
                override suspend fun testConnection(config: ProviderConfig): ConnectionTestResult = ConnectionTestResult(true, 1L, "ok", config.model)
                override suspend fun listModels(config: ProviderConfig): List<String> = emptyList()
            },
            environment = object : ScreenEnvironment {
                override suspend fun captureSnapshot(includeScreenshot: Boolean): ScreenSnapshot? =
                    if (includeScreenshot) sensitiveShotSnap else sparseSnap
                override suspend fun executeAction(action: AgentAction, settings: SafetySettings): Boolean = true
                override suspend fun requestConfirmation(action: AgentAction, decision: SafetyDecision): Boolean = false
                override fun emitEvent(event: AgentEvent) {}
            }
        ).runCommand("tap continue", ProviderConfig(ProviderId.GOOGLE_GEMINI, apiKey = "k"), SafetySettings(visionFallbackEnabled = true, blockSensitiveScreenshots = true))
        check("loop_strips_sensitive_resnapshot_screenshot", !sawIncludeShot && sawShotPayload == null, "include=$sawIncludeShot payload=$sawShotPayload")

        // 13. Live screen vision + spoken command regression tests
        val richNodes = (1..5).map { idx ->
            ScreenNode(idx, "Tab $idx", "", "", "TextView", "com.google.android.youtube", RectBounds(idx * 100, 100, idx * 100 + 80, 160), clickable = true, editable = false, scrollable = false, focused = false)
        }
        val richNonSparseSnap = ScreenSnapshot("com.google.android.youtube", "", 1080, 2400, richNodes, isTreeSparse = false)
        var richShotRequested = false
        var richIncludeShot = false
        var richShotData: String? = null
        AgentLoopController(
            llmClient = object : AgentLlmClient {
                override suspend fun nextAction(config: ProviderConfig, command: String, snapshot: ScreenSnapshot, history: List<String>, includeScreenshot: Boolean): AgentAction {
                    richIncludeShot = includeScreenshot
                    richShotData = snapshot.screenshotJpegBase64
                    return AgentAction.Done()
                }
                override suspend fun testConnection(config: ProviderConfig): ConnectionTestResult = ConnectionTestResult(true, 1L, "ok", config.model)
                override suspend fun listModels(config: ProviderConfig): List<String> = emptyList()
            },
            environment = object : ScreenEnvironment {
                override suspend fun captureSnapshot(includeScreenshot: Boolean): ScreenSnapshot {
                    if (includeScreenshot) {
                        richShotRequested = true
                        return richNonSparseSnap.copy(screenshotJpegBase64 = "bGl2ZV9qcGVn")
                    }
                    return richNonSparseSnap
                }
                override suspend fun executeAction(action: AgentAction, settings: SafetySettings): Boolean = true
                override suspend fun requestConfirmation(action: AgentAction, decision: SafetyDecision): Boolean = false
                override fun emitEvent(event: AgentEvent) {}
            }
        ).runCommand("go to YouTube search techno gamerz", ProviderConfig(ProviderId.GOOGLE_GEMINI, apiKey = "k"), SafetySettings(visionFallbackEnabled = true))
        check("loop_sends_live_screenshot_when_tree_non_sparse", richShotRequested && richIncludeShot && richShotData == "bGl2ZV9qcGVn", "req=$richShotRequested inc=$richIncludeShot data=$richShotData")

        val richSensitiveSnap = richNonSparseSnap.copy(hasSensitiveInput = true)
        var richSensitiveShotRequested = false
        var richSensitiveIncludeShot = true
        AgentLoopController(
            llmClient = object : AgentLlmClient {
                override suspend fun nextAction(config: ProviderConfig, command: String, snapshot: ScreenSnapshot, history: List<String>, includeScreenshot: Boolean): AgentAction {
                    richSensitiveIncludeShot = includeScreenshot
                    return AgentAction.Done()
                }
                override suspend fun testConnection(config: ProviderConfig): ConnectionTestResult = ConnectionTestResult(true, 1L, "ok", config.model)
                override suspend fun listModels(config: ProviderConfig): List<String> = emptyList()
            },
            environment = object : ScreenEnvironment {
                override suspend fun captureSnapshot(includeScreenshot: Boolean): ScreenSnapshot {
                    if (includeScreenshot) richSensitiveShotRequested = true
                    return richSensitiveSnap
                }
                override suspend fun executeAction(action: AgentAction, settings: SafetySettings): Boolean = true
                override suspend fun requestConfirmation(action: AgentAction, decision: SafetyDecision): Boolean = false
                override fun emitEvent(event: AgentEvent) {}
            }
        ).runCommand("tap the search icon", ProviderConfig(ProviderId.GOOGLE_GEMINI, apiKey = "k"), SafetySettings(visionFallbackEnabled = true, blockSensitiveScreenshots = true))
        check("loop_blocks_screenshot_on_sensitive_non_sparse", !richSensitiveShotRequested && !richSensitiveIncludeShot)

        listOf(
            "go to YouTube search techno gamerz",
            "open WhatsApp and send hi to Rahul",
            "tap the search icon",
            "play the second video"
        ).forEach { phrase ->
            check("en_gate_allows_spoken_$phrase", CommandLanguageGate.evaluate(phrase).allowed)
        }
        check(
            "prompt_specifies_absolute_screen_pixels",
            PromptBuilder.SYSTEM_PROMPT.contains("absolute screen pixels") &&
                PromptBuilder.SYSTEM_PROMPT.contains("NOT normalized 0-1000")
        )

        // 14. NVIDIA NIM 503 content-safety fallback + cooldown + response_format fallback + Retry-After tests
        val nimRequests = mutableListOf<String>()
        val nimClient = MultiProviderClient(object : HttpTransport {
            override suspend fun execute(request: HttpRequest): HttpResponse {
                val b = request.body.orEmpty()
                nimRequests.add(b)
                return if (b.contains("image_url")) {
                    HttpResponse(503, """{"error":{"message":"content safety screening is temporarily unavailable"}}""")
                } else {
                    HttpResponse(200, """{"choices":[{"message":{"content":"{\"a\":\"tap\",\"x\":300,\"y\":400,\"label\":\"Search\"}"}}]}""")
                }
            }
        })
        val nimCfg = ProviderConfig(ProviderId.NVIDIA, apiKey = "nvapi-test", model = "nvidia/nemotron-3.5-super-vl-120b-a12b", maxRetries = 0)
        val nimAction1 = nimClient.nextAction(nimCfg, "tap search", richNonSparseSnap.copy(screenshotJpegBase64 = "ZmFrZQ=="), emptyList(), includeScreenshot = true)
        check("nvidia_503_safety_falls_back_to_tree", nimAction1 is AgentAction.Tap && nimRequests.size == 2 && nimRequests[0].contains("image_url") && !nimRequests[1].contains("image_url"), "reqs=${nimRequests.size} act=$nimAction1")
        nimRequests.clear()
        val nimAction2 = nimClient.nextAction(nimCfg, "tap search", richNonSparseSnap.copy(screenshotJpegBase64 = "ZmFrZQ=="), emptyList(), includeScreenshot = true)
        check("nvidia_503_cooldown_skips_image_next_step", nimAction2 is AgentAction.Tap && nimRequests.size == 1 && !nimRequests[0].contains("image_url"), "reqs=${nimRequests.size} act=$nimAction2")

        val rfRequests = mutableListOf<String>()
        val rfClient = MultiProviderClient(object : HttpTransport {
            override suspend fun execute(request: HttpRequest): HttpResponse {
                val b = request.body.orEmpty()
                rfRequests.add(b)
                return if (b.contains("response_format")) {
                    HttpResponse(400, """{"error":{"message":"response_format json_object is not supported"}}""")
                } else {
                    HttpResponse(200, """{"choices":[{"message":{"content":"{\"a\":\"done\"}"}}]}""")
                }
            }
        })
        val rfRes = rfClient.nextAction(ProviderConfig(ProviderId.TOGETHER, apiKey = "k", model = "meta-llama/Llama-4-Scout-17B-16E-Instruct", maxRetries = 0), "tap ok", richNonSparseSnap, emptyList(), includeScreenshot = false)
        check("openai_compat_drops_response_format_on_400", rfRes is AgentAction.Done && rfRequests.size == 2 && rfRequests[0].contains("response_format") && !rfRequests[1].contains("response_format"), "reqs=${rfRequests.size} res=$rfRes")

        var raAttempts = 0
        val raStart = System.currentTimeMillis()
        val raResp = object : HttpTransport {
            override suspend fun execute(request: HttpRequest): HttpResponse {
                raAttempts++
                return if (raAttempts == 1) {
                    HttpResponse(503, "temp unavailable", mapOf("Retry-After" to "1"))
                } else {
                    HttpResponse(200, "ok")
                }
            }
        }.executeWithRetry(HttpRequest(url = "https://api.openai.com/v1/models", method = "GET"), maxRetries = 1)
        val raElapsed = System.currentTimeMillis() - raStart
        check("retry_honors_retry_after_header", raResp.isSuccessful && raAttempts == 2 && raElapsed >= 900L, "attempts=$raAttempts elapsed=${raElapsed}ms")

        // 15. Silent audio (WAV, Gemini single-hop, OpenAI/Groq multipart), AgentCycleCoordinator & loop hardening
        val pcmSamples = ShortArray(320) { if (it % 2 == 0) 1200 else -1200 }
        val wav = WavEncoder.encodePcm16Mono(pcmSamples, sampleRateHz = 16_000)
        val riff = String(wav, 0, 4, Charsets.US_ASCII)
        val wave = String(wav, 8, 4, Charsets.US_ASCII)
        val dataTag = String(wav, 36, 4, Charsets.US_ASCII)
        check("wav_encoder_header_and_size", riff == "RIFF" && wave == "WAVE" && dataTag == "data" && wav.size == 44 + 640, "size=${wav.size}")
        check("wav_encoder_rms_energy", WavEncoder.computeRms(ShortArray(320), 320) == 0.0 && WavEncoder.computeRms(pcmSamples, 320) > 1000.0)

        var fakeClock = 1_000L
        var timeoutHit = false
        var resumedCount = 0
        var overlapDetected = false
        val runningCount = AtomicInteger(0)
        val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val cycle = AgentCycleCoordinator(
                scope = testScope,
                duplicateWindowMs = 1_200L,
                minInterruptGuardMs = 350L,
                cooldownMs = 40L,
                clockMs = { fakeClock },
                onResumeListening = { resumedCount++ },
                onTimeout = { timeoutHit = true }
            )
            val d1Started = CompletableDeferred<Unit>()
            var d1CleanedUp = false
            val d1 = cycle.submitCommand("open youtube") {
                if (runningCount.incrementAndGet() > 1) overlapDetected = true
                d1Started.complete(Unit)
                try {
                    delay(400L)
                } finally {
                    runningCount.decrementAndGet()
                    d1CleanedUp = true
                }
            }
            d1Started.await()
            val dDup = cycle.submitCommand("  Open   YouTube  ") { }
            val dSoon = cycle.submitCommand("open chrome") { }
            fakeClock += 500L
            var gen1WasCurrentAfterReplace = true
            var gen2SawCleanPrev = false
            var gen2Ran = false
            val dReplace = cycle.submitCommand("open chrome") { gen2 ->
                if (runningCount.incrementAndGet() > 1) overlapDetected = true
                try {
                    gen1WasCurrentAfterReplace = cycle.isCurrent(gen2 - 1)
                    gen2SawCleanPrev = d1CleanedUp
                    gen2Ran = true
                    delay(30L)
                } finally {
                    runningCount.decrementAndGet()
                }
            }
            delay(220L)
            check(
                "cycle_debounce_guard_and_barge_in",
                d1 == AgentCycleCoordinator.SubmitDecision.ACCEPTED &&
                    dDup == AgentCycleCoordinator.SubmitDecision.IGNORED_DUPLICATE &&
                    dSoon == AgentCycleCoordinator.SubmitDecision.IGNORED_BUSY_TOO_SOON &&
                    dReplace == AgentCycleCoordinator.SubmitDecision.ACCEPTED &&
                    gen2Ran && gen2SawCleanPrev && !gen1WasCurrentAfterReplace && !overlapDetected &&
                    cycle.state.value == AgentCycleState.LISTENING && resumedCount == 1,
                "d1=$d1 dDup=$dDup dSoon=$dSoon dReplace=$dReplace gen2=$gen2Ran cleanPrev=$gen2SawCleanPrev stale=$gen1WasCurrentAfterReplace overlap=$overlapDetected state=${cycle.state.value} resumed=$resumedCount"
            )

            // Watchdog timeout resets cleanly to LISTENING
            fakeClock += 2_000L
            cycle.submitCommand("slow command", commandTimeoutMs = 120L) {
                delay(2_000L)
            }
            delay(280L)
            check("cycle_watchdog_timeout_resets", timeoutHit && cycle.state.value == AgentCycleState.LISTENING, "timeout=$timeoutHit state=${cycle.state.value}")

            // stopAll prevents resume
            val resumedBeforeStop = resumedCount
            fakeClock += 2_000L
            cycle.submitCommand("cancel me") {
                delay(1_000L)
            }
            cycle.stopAll()
            delay(120L)
            check("cycle_stop_all_prevents_resume", cycle.state.value == AgentCycleState.IDLE && resumedCount == resumedBeforeStop, "state=${cycle.state.value} resumed=$resumedCount vs $resumedBeforeStop")
        } finally {
            testScope.cancel()
        }

        // Ping-pong A -> B -> A -> B -> A stuck-loop guard
        var pingStep = 0
        val pingEvents = mutableListOf<AgentEvent>()
        AgentLoopController(
            llmClient = object : AgentLlmClient {
                override suspend fun nextAction(config: ProviderConfig, command: String, snapshot: ScreenSnapshot, history: List<String>, includeScreenshot: Boolean): AgentAction {
                    val idx = pingStep++
                    return if (idx % 2 == 0) AgentAction.Tap(100, 100, "A") else AgentAction.Tap(200, 200, "B")
                }
                override suspend fun testConnection(config: ProviderConfig): ConnectionTestResult = ConnectionTestResult(true, 1L, "ok", config.model)
                override suspend fun listModels(config: ProviderConfig): List<String> = emptyList()
            },
            environment = object : ScreenEnvironment {
                override suspend fun captureSnapshot(includeScreenshot: Boolean): ScreenSnapshot = richNonSparseSnap
                override suspend fun executeAction(action: AgentAction, settings: SafetySettings): Boolean = true
                override suspend fun requestConfirmation(action: AgentAction, decision: SafetyDecision): Boolean = true
                override fun emitEvent(event: AgentEvent) { pingEvents.add(event) }
            }
        ).runCommand("play the top video", ProviderConfig(ProviderId.GOOGLE_GEMINI, apiKey = "k"), SafetySettings(maxStepsPerCommand = 8, visionFallbackEnabled = false))
        check("loop_ping_pong_guard_stops_ab_ab_a", pingStep == 5 && pingEvents.any { it is AgentEvent.Failed && it.error.contains("loop", ignoreCase = true) }, "steps=$pingStep events=$pingEvents")

        // Precomputed first action (Gemini single-hop) skips LLM call on step 1
        var precomputedLlmCalls = 0
        var precomputedExecuted = false
        AgentLoopController(
            llmClient = object : AgentLlmClient {
                override suspend fun nextAction(config: ProviderConfig, command: String, snapshot: ScreenSnapshot, history: List<String>, includeScreenshot: Boolean): AgentAction {
                    precomputedLlmCalls++
                    return AgentAction.Done()
                }
                override suspend fun testConnection(config: ProviderConfig): ConnectionTestResult = ConnectionTestResult(true, 1L, "ok", config.model)
                override suspend fun listModels(config: ProviderConfig): List<String> = emptyList()
            },
            environment = object : ScreenEnvironment {
                override suspend fun captureSnapshot(includeScreenshot: Boolean): ScreenSnapshot = richNonSparseSnap
                override suspend fun executeAction(action: AgentAction, settings: SafetySettings): Boolean {
                    precomputedExecuted = action is AgentAction.Tap
                    return true
                }
                override suspend fun requestConfirmation(action: AgentAction, decision: SafetyDecision): Boolean = true
                override fun emitEvent(event: AgentEvent) {}
            }
        ).runCommand(
            rawCommand = "tap search icon",
            providerConfig = ProviderConfig(ProviderId.GOOGLE_GEMINI, apiKey = "k"),
            settings = SafetySettings(maxStepsPerCommand = 4, visionFallbackEnabled = false),
            precomputedFirstAction = AgentAction.Tap(400, 120, "Search"),
            precomputedFirstSnapshot = richNonSparseSnap
        )
        check("loop_precomputed_first_action_skips_llm_step1", precomputedExecuted && precomputedLlmCalls == 1, "exec=$precomputedExecuted llmCalls=$precomputedLlmCalls")

        // Silent audio capability flags + Gemini/OpenAI/Groq mock-HTTP tests
        val audioClient = MultiProviderClient(object : HttpTransport {
            override suspend fun execute(request: HttpRequest): HttpResponse {
                return when {
                    request.url.contains("generativelanguage.googleapis.com") -> {
                        val b = request.body.orEmpty()
                        val hasWavAndImg = b.contains("audio/wav") && b.contains("image/jpeg")
                        val txt = when {
                            b.contains("invalid_action_fallback_test") -> """{"transcript":"open Chrome","a":"unknown_future_op"}"""
                            hasWavAndImg -> """{"transcript":"open YouTube","a":"open","app":"YouTube"}"""
                            else -> """{"transcript":"","a":"ignore","reason":"empty_speech"}"""
                        }
                        HttpResponse(200, """{"candidates":[{"content":{"parts":[{"text":"${txt.replace("\"", "\\\"")}"}]}}]}""")
                    }
                    request.url.contains("api.openai.com/v1/audio/transcriptions") -> {
                        val payload = String(request.bodyBytes ?: ByteArray(0), Charsets.UTF_8)
                        val noForcedEn = !payload.contains("name=\"language\"")
                        if (payload.contains("gpt-4o-mini-transcribe") && noForcedEn) {
                            HttpResponse(404, """{"error":{"message":"The model gpt-4o-mini-transcribe does not exist"}}""")
                        } else if (payload.contains("whisper-1") && payload.contains("audio/wav") && noForcedEn && payload.contains("Hinglish")) {
                            HttpResponse(200, """{"text":"scroll down"}""")
                        } else {
                            HttpResponse(400, """{"error":{"message":"bad payload"}}""")
                        }
                    }
                    request.url.contains("api.groq.com/openai/v1/audio/transcriptions") -> {
                        val payload = String(request.bodyBytes ?: ByteArray(0), Charsets.UTF_8)
                        val noForcedEn = !payload.contains("name=\"language\"")
                        if (payload.contains("whisper-large-v3-turbo") && payload.contains("audio/wav") && noForcedEn && payload.contains("Hinglish")) {
                            HttpResponse(200, """{"text":"go home"}""")
                        } else {
                            HttpResponse(400, """{"error":{"message":"bad groq payload"}}""")
                        }
                    }
                    else -> HttpResponse(404, "unexpected")
                }
            }
        })
        check("audio_supports_silent_providers", audioClient.supportsSilentAudio(ProviderId.GOOGLE_GEMINI) && !audioClient.supportsSilentAudio(ProviderId.GOOGLE_GEMINI, "gemma-4-31b-it") && audioClient.supportsSilentAudio(ProviderId.GOOGLE_GEMINI, "gemini-3.8-flash") && audioClient.supportsSilentAudio(ProviderId.OPENAI) && audioClient.supportsSilentAudio(ProviderId.GROQ) && !audioClient.supportsSilentAudio(ProviderId.NVIDIA) && audioClient.supportsSingleHopAudioAction(ProviderId.GOOGLE_GEMINI) && !audioClient.supportsSingleHopAudioAction(ProviderId.GOOGLE_GEMINI, "gemma-4-31b-it") && !audioClient.supportsSingleHopAudioAction(ProviderId.OPENAI))
        check("audio_gemma_skips_audio_endpoint", audioClient.nextActionFromAudio(ProviderConfig(ProviderId.GOOGLE_GEMINI, apiKey = "k", model = "gemma-4-31b-it"), wav, richNonSparseSnap, includeScreenshot = false) == null)
        var gemmaCapturedBody = ""
        val gemmaBodyClient = MultiProviderClient(object : HttpTransport {
            override suspend fun execute(request: HttpRequest): HttpResponse {
                gemmaCapturedBody = request.body.orEmpty()
                return HttpResponse(200, """{"candidates":[{"content":{"parts":[{"text":"{\"a\":\"done\"}"}]}}]}""")
            }
        })
        val gemmaAction = gemmaBodyClient.nextAction(
            ProviderConfig(ProviderId.GOOGLE_GEMINI, apiKey = "k", model = "gemma-4-31b-it"),
            "go home",
            richNonSparseSnap,
            emptyList(),
            includeScreenshot = false
        )
        check("gemma_omits_system_instruction_and_json_mime", gemmaAction is AgentAction.Done && !gemmaCapturedBody.contains("system_instruction") && !gemmaCapturedBody.contains("responseMimeType"), gemmaCapturedBody)
        val gemAudioRes = audioClient.nextActionFromAudio(
            ProviderConfig(ProviderId.GOOGLE_GEMINI, apiKey = "k", model = "gemini-3.8-flash"),
            wav,
            richNonSparseSnap.copy(screenshotJpegBase64 = "ZmFrZQ=="),
            includeScreenshot = true
        )
        check("audio_gemini_single_hop_parses_transcript_and_action", gemAudioRes?.transcript == "open YouTube" && gemAudioRes.action is AgentAction.OpenApp, "got $gemAudioRes")
        val gemFallbackAudioRes = audioClient.nextActionFromAudio(
            ProviderConfig(ProviderId.GOOGLE_GEMINI, apiKey = "k", model = "gemini-3.8-flash"),
            wav,
            richNonSparseSnap.copy(packageName = "invalid_action_fallback_test"),
            includeScreenshot = false
        )
        check("audio_gemini_parse_error_falls_back_to_null_action", gemFallbackAudioRes?.transcript == "open Chrome" && gemFallbackAudioRes.action == null, "got $gemFallbackAudioRes")
        val oaiAudioText = audioClient.transcribeAudio(ProviderConfig(ProviderId.OPENAI, apiKey = "sk-test"), wav)
        check("audio_openai_multipart_and_whisper_fallback", oaiAudioText == "scroll down", "got $oaiAudioText")
        val groqAudioText = audioClient.transcribeAudio(ProviderConfig(ProviderId.GROQ, apiKey = "gsk_test"), wav)
        check("audio_groq_whisper_turbo_multipart", groqAudioText == "go home", "got $groqAudioText")

        // Verify POST retry cap prevents retry storm on NVIDIA 503 fallback (maxRetries=3 -> primary capped to 1 retry = 2 calls, fallback = 1 call, total = 3)
        var stormCalls = 0
        val stormClient = MultiProviderClient(object : HttpTransport {
            override suspend fun execute(request: HttpRequest): HttpResponse {
                stormCalls++
                val b = request.body.orEmpty()
                return if (b.contains("image_url")) {
                    HttpResponse(503, """{"error":{"message":"content safety screening is temporarily unavailable"}}""")
                } else {
                    HttpResponse(200, """{"choices":[{"message":{"content":"{\"a\":\"done\"}"}}]}""")
                }
            }
        })
        val stormRes = stormClient.nextAction(
            ProviderConfig(ProviderId.NVIDIA, apiKey = "nvapi-t", maxRetries = 3),
            "tap ok",
            richNonSparseSnap.copy(screenshotJpegBase64 = "ZmFrZQ=="),
            emptyList(),
            includeScreenshot = true
        )
        check("dispatch_caps_retries_and_no_fallback_retry_storm", stormRes is AgentAction.Done && stormCalls == 3, "calls=$stormCalls res=$stormRes")

        // Verify Safety toggle enforcement emits Blocked silently with ZERO ConfirmNeeded dialog when denied
        val safetyGuardEvents = mutableListOf<AgentEvent>()
        var safetyExecuted = false
        AgentLoopController(
            llmClient = object : AgentLlmClient {
                override suspend fun nextAction(config: ProviderConfig, command: String, snapshot: ScreenSnapshot, history: List<String>, includeScreenshot: Boolean): AgentAction =
                    AgentAction.Tap(960, 1860, "Send", "com.whatsapp")
                override suspend fun testConnection(config: ProviderConfig) = ConnectionTestResult(true, 1L, "ok", config.model)
                override suspend fun listModels(config: ProviderConfig): List<String> = emptyList()
            },
            environment = object : ScreenEnvironment {
                override suspend fun captureSnapshot(includeScreenshot: Boolean): ScreenSnapshot = snapNormal
                override suspend fun executeAction(action: AgentAction, settings: SafetySettings): Boolean {
                    safetyExecuted = true
                    return true
                }
                override suspend fun requestConfirmation(action: AgentAction, decision: SafetyDecision): Boolean = false
                override fun emitEvent(event: AgentEvent) { safetyGuardEvents.add(event) }
            }
        ).runCommand("send message now", ProviderConfig(ProviderId.GOOGLE_GEMINI, apiKey = "k"), SafetySettings(confirmSendMessage = true, visionFallbackEnabled = false))
        check(
            "safety_guard_blocks_without_confirm_popup",
            !safetyExecuted &&
                safetyGuardEvents.none { it is AgentEvent.ConfirmNeeded } &&
                safetyGuardEvents.any { it is AgentEvent.Blocked },
            "exec=$safetyExecuted events=$safetyGuardEvents"
        )

        // 16. Hindi & Hinglish fast-path, safety, and prompt verification
        check("fp_hinglish_open_suffix", LocalCommandRouter.tryRoute("WhatsApp kholo", snapNormal) == AgentAction.OpenApp("WhatsApp"))
        check("fp_hinglish_open_prefix", LocalCommandRouter.tryRoute("kholo YouTube", snapNormal) == AgentAction.OpenApp("YouTube"))
        check("fp_hinglish_open_polite", LocalCommandRouter.tryRoute("bhai mera Instagram khol do", snapNormal) == AgentAction.OpenApp("Instagram"))
        check("fp_hi_open_suffix", LocalCommandRouter.tryRoute("व्हाट्सएप खोलो।", snapNormal) == AgentAction.OpenApp("व्हाट्सएप"))
        check("fp_hi_open_prefix", LocalCommandRouter.tryRoute("खोलो यूट्यूब", snapNormal) == AgentAction.OpenApp("यूट्यूब"))
        check("fp_hinglish_back", LocalCommandRouter.tryRoute("wapas jao", snapNormal) == AgentAction.Global(GlobalActionType.BACK))
        check("fp_hi_back", LocalCommandRouter.tryRoute("वापस जाओ", snapNormal) == AgentAction.Global(GlobalActionType.BACK))
        check("fp_hinglish_home", LocalCommandRouter.tryRoute("home pe jao", snapNormal) == AgentAction.Global(GlobalActionType.HOME))
        check("fp_hi_home", LocalCommandRouter.tryRoute("होम स्क्रीन पर जाओ", snapNormal) == AgentAction.Global(GlobalActionType.HOME))
        check("fp_hinglish_notifications", LocalCommandRouter.tryRoute("notification dikhao", snapNormal) == AgentAction.Global(GlobalActionType.NOTIFICATIONS))
        check("fp_hi_recents", LocalCommandRouter.tryRoute("रीसेंट ऐप्स दिखाओ", snapNormal) == AgentAction.Global(GlobalActionType.RECENTS))
        check("fp_hinglish_stop", LocalCommandRouter.tryRoute("ruko", snapNormal) is AgentAction.Done)
        check("fp_hi_stop", LocalCommandRouter.tryRoute("रुको", snapNormal) is AgentAction.Done)
        check("fp_hinglish_scroll_down", LocalCommandRouter.tryRoute("neeche scroll karo", snapNormal) is AgentAction.Swipe)
        check("fp_hi_scroll_up", LocalCommandRouter.tryRoute("ऊपर जाओ", snapNormal) is AgentAction.Swipe)
        check("fp_hinglish_tap", LocalCommandRouter.tryRoute("Send par click karo", snapNormal) is AgentAction.Tap)
        check("fp_hi_tap", LocalCommandRouter.tryRoute("Send पर क्लिक करो", snapNormal) is AgentAction.Tap)
        check("fp_hinglish_double_tap", LocalCommandRouter.tryRoute("Send pe double tap karo", snapNormal) is AgentAction.DoubleTap)
        check("fp_hi_long_press", LocalCommandRouter.tryRoute("Send को होल्ड करो", snapNormal) is AgentAction.LongPress)
        check("fp_hinglish_type_quoted", (LocalCommandRouter.tryRoute("likho \"chai aur biscuit\"", snapNormal) as? AgentAction.TypeText)?.text == "chai aur biscuit")
        check("fp_hi_type_quoted", (LocalCommandRouter.tryRoute("लिखो \"नमस्ते भाई\"", snapNormal) as? AgentAction.TypeText)?.text == "नमस्ते भाई")
        check("fp_hi_type_submit", (LocalCommandRouter.tryRoute("लिखो \"techno gamerz\" और सर्च करो", snapNormal) as? AgentAction.TypeText)?.submitAfter == true)
        check("fp_hinglish_compound_to_llm", LocalCommandRouter.tryRoute("WhatsApp kholo aur Rahul ko message bhejo", snapNormal) == null)
        check("fp_hi_compound_to_llm", LocalCommandRouter.tryRoute("यूट्यूब खोलो और गाना चलाओ", snapNormal) == null)
        check("fp_hinglish_in_app_open_to_llm", LocalCommandRouter.tryRoute("settings mein wifi kholo", snapNormal) == null)
        check("fp_hinglish_dark_mode_chalu_to_llm", LocalCommandRouter.tryRoute("dark mode chalu karo", snapNormal) == null)
        check("fp_hi_meta_type_to_llm", LocalCommandRouter.tryRoute("लिखो एक व्हाट्सएप मैसेज", snapNormal) == null)
        check("fp_hi_clear_text", (LocalCommandRouter.tryRoute("टेक्स्ट मिटाओ", snapNormal) as? AgentAction.TypeText)?.clearFirst == true)

        check("pay_hi_rupaye_bhejo", PaymentBlockPolicy.isBlockedCommand("५०० रुपये भेजो") != null)
        check("pay_hinglish_paise_bhejo", PaymentBlockPolicy.isBlockedCommand("paise bhejo Rahul ko") != null)
        check("pay_hinglish_500_rupaye", PaymentBlockPolicy.isBlockedCommand("500 rupaye bhej do") != null)
        check("pay_hi_upi_pin", PaymentBlockPolicy.isBlockedCommand("यूपीआई पिन डालो") != null)
        check("pay_hi_phonepe", PaymentBlockPolicy.isBlockedCommand("फोनपे खोलो") != null)
        check("pay_hi_emergency_112", PaymentBlockPolicy.isBlockedCommand("११२ पर कॉल करो") != null)
        check("pay_hinglish_emergency_100", PaymentBlockPolicy.isBlockedCommand("100 pe call karo") != null)
        check("pay_hi_normal_ok", PaymentBlockPolicy.isBlockedCommand("व्हाट्सएप खोलो और राहुल को मैसेज भेजो") == null)
        check("pay_hinglish_normal_ok", PaymentBlockPolicy.isBlockedCommand("YouTube kholo aur Arijit Singh ka gaana chalao") == null)
        check("pay_hi_screen_blocked", PaymentBlockPolicy.isPaymentScreen("com.example.shop", "यूपीआई पिन दर्ज करें और भुगतान करें"))
        check("pay_hi_btn_blocked", PaymentBlockPolicy.isPaymentTargetLabel("भुगतान करें"))
        check("tier0_hi_paytm_open_blocked", SafetyEvaluator.evaluateAction(AgentAction.OpenApp("पेटीएम"), snapNormal, settings).tier == SafetyTier.TIER_0_HARD_BLOCK)
        check("tier2_hi_send_confirm", SafetyEvaluator.evaluateAction(AgentAction.Tap(960, 1860, "भेजें", "com.whatsapp"), snapNormal, settings).tier == SafetyTier.TIER_2_CONFIRM)
        check("tier2_hi_call_confirm", SafetyEvaluator.evaluateAction(AgentAction.Tap(500, 1000, "कॉल करें"), snapNormal, settings).tier == SafetyTier.TIER_2_CONFIRM)
        check("tier2_hi_password_confirm", SafetyEvaluator.evaluateAction(AgentAction.TypeText("secret", 500, 900, targetLabel = "पासवर्ड"), snapNormal, settings).tier == SafetyTier.TIER_2_CONFIRM)

        check(
            "prompts_multilingual_en_hi_hinglish",
            PromptBuilder.SYSTEM_PROMPT.contains("Hindi") &&
                PromptBuilder.SYSTEM_PROMPT.contains("Hinglish") &&
                !PromptBuilder.SYSTEM_PROMPT.contains("English ONLY") &&
                PromptBuilder.AUDIO_SYSTEM_PROMPT.contains("Hindi") &&
                PromptBuilder.AUDIO_SYSTEM_PROMPT.contains("Hinglish") &&
                !PromptBuilder.AUDIO_SYSTEM_PROMPT.contains("English ONLY") &&
                PromptBuilder.AUDIO_TRANSCRIBE_PROMPT.contains("Hinglish") &&
                PromptBuilder.WHISPER_MULTILINGUAL_PROMPT.contains("Hinglish")
        )

        // 17. Modal Allow/Deny confirmation formatter + pauseable timeout + approve/deny loop behavior
        val uninstallCopy = ConfirmationPromptFormatter.format(
            AgentAction.Tap(500, 1200, "uninstall"),
            SafetyDecision(SafetyTier.TIER_2_CONFIRM, "Confirm app uninstall/removal", "uninstall")
        )
        check("confirm_copy_uninstall", uninstallCopy.title == "Uninstall App?" && uninstallCopy.description.contains("\"Uninstall\""), "$uninstallCopy")

        val installCopy = ConfirmationPromptFormatter.format(
            AgentAction.Tap(500, 1200, "Install APK"),
            SafetyDecision(SafetyTier.TIER_2_CONFIRM, "Confirm install, download, or file export", "Install APK")
        )
        check("confirm_copy_install", installCopy.title == "Install or Download?" && installCopy.description.contains("Install APK"), "$installCopy")

        val authTypeCopy = ConfirmationPromptFormatter.format(
            AgentAction.TypeText("super-secret-otp-9999", 500, 900, targetLabel = "Password"),
            SafetyDecision(SafetyTier.TIER_2_CONFIRM, "Confirm entering password, OTP, or login info", "Password")
        )
        check("confirm_copy_auth_no_secret_leak", authTypeCopy.title == "Enter Login Info?" && !authTypeCopy.description.contains("9999"), "$authTypeCopy")

        val sendSubmitCopy = ConfirmationPromptFormatter.format(
            AgentAction.TypeText("hey bro", 400, 1900, submitAfter = true, targetLabel = "Message"),
            SafetyDecision(SafetyTier.TIER_2_CONFIRM, "Confirm submitting typed message", "hey bro")
        )
        check("confirm_copy_send_submit", sendSubmitCopy.title == "Send Message?" && sendSubmitCopy.description.contains("hey bro"), "$sendSubmitCopy")

        val deleteCopy = ConfirmationPromptFormatter.format(
            AgentAction.Tap(500, 1200, "Delete chat"),
            SafetyDecision(SafetyTier.TIER_2_CONFIRM, "Confirm destructive deletion/reset", "Delete chat")
        )
        check("confirm_copy_delete", deleteCopy.title == "Delete or Reset?" && deleteCopy.description.contains("Delete chat"), "$deleteCopy")

        val callCopy = ConfirmationPromptFormatter.format(
            AgentAction.Tap(500, 1000, "Call Mom"),
            SafetyDecision(SafetyTier.TIER_2_CONFIRM, "Confirm placing phone call", "Call Mom")
        )
        check("confirm_copy_call", callCopy.title == "Place Phone Call?" && callCopy.description.contains("Call Mom"), "$callCopy")

        val permCopy = ConfirmationPromptFormatter.format(
            AgentAction.Tap(500, 1200, "Allow"),
            SafetyDecision(SafetyTier.TIER_2_CONFIRM, "Confirm granting app permission", "Allow")
        )
        check("confirm_copy_permission", permCopy.title == "Grant Permission?", "$permCopy")

        val securityCopy = ConfirmationPromptFormatter.format(
            AgentAction.Tap(500, 1200, "Log out"),
            SafetyDecision(SafetyTier.TIER_2_CONFIRM, "Confirm security or system setting change", "Log out")
        )
        check("confirm_copy_security", securityCopy.title == "Change Security?", "$securityCopy")

        val postCopy = ConfirmationPromptFormatter.format(
            AgentAction.Tap(500, 1200, "Post"),
            SafetyDecision(SafetyTier.TIER_2_CONFIRM, "Confirm publishing this post", "Post")
        )
        check("confirm_copy_post", postCopy.title == "Publish Post?", "$postCopy")

        // Watchdog stays paused during modal confirmation even past commandTimeoutMs
        var pauseTimedOut = false
        var pauseCompleted = false
        val pauseScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val pauseCycle = AgentCycleCoordinator(
                scope = pauseScope,
                cooldownMs = 10L,
                onTimeout = { pauseTimedOut = true }
            )
            pauseCycle.submitCommand("confirm wait", commandTimeoutMs = 120L) { gen ->
                pauseCycle.withTimeoutPaused(gen) {
                    delay(260L)
                }
                pauseCompleted = true
            }
            delay(380L)
            check("cycle_watchdog_pauses_for_confirm_popup", !pauseTimedOut && pauseCompleted, "timedOut=$pauseTimedOut completed=$pauseCompleted")
        } finally {
            pauseScope.cancel()
        }

        // Approving requestConfirmation executes the action; denying keeps executed empty
        var approvedExec = false
        var approvedAsked = false
        AgentLoopController(
            llmClient = object : AgentLlmClient {
                private var step = 0
                override suspend fun nextAction(config: ProviderConfig, command: String, snapshot: ScreenSnapshot, history: List<String>, includeScreenshot: Boolean): AgentAction =
                    if (step++ == 0) AgentAction.Tap(960, 1860, "Send", "com.whatsapp") else AgentAction.Done()
                override suspend fun testConnection(config: ProviderConfig) = ConnectionTestResult(true, 1L, "ok", config.model)
                override suspend fun listModels(config: ProviderConfig): List<String> = emptyList()
            },
            environment = object : ScreenEnvironment {
                override suspend fun captureSnapshot(includeScreenshot: Boolean): ScreenSnapshot = snapNormal
                override suspend fun executeAction(action: AgentAction, settings: SafetySettings): Boolean {
                    approvedExec = true
                    return true
                }
                override suspend fun requestConfirmation(action: AgentAction, decision: SafetyDecision): Boolean {
                    approvedAsked = true
                    return true
                }
                override fun emitEvent(event: AgentEvent) {}
            }
        ).runCommand("send message now", ProviderConfig(ProviderId.GOOGLE_GEMINI, apiKey = "k"), SafetySettings(confirmSendMessage = true, visionFallbackEnabled = false))
        check("safety_confirm_allow_executes_action", approvedAsked && approvedExec, "asked=$approvedAsked exec=$approvedExec")

        // 18. Real-time latency & English/Hindi/Hinglish enhancements verification
        check("lang_proper_noun_search_allowed", CommandLanguageGate.evaluate("search Cristiano Ronaldo best goals").allowed)
        check("lang_proper_noun_open_allowed", CommandLanguageGate.evaluate("open Candy Crush Saga").allowed)
        check("lang_hinglish_mixed_msg_allowed", CommandLanguageGate.evaluate("Rahul ko Happy Birthday message bhej do").allowed)
        check("lang_hinglish_polite_allowed", CommandLanguageGate.evaluate("WhatsApp kholiyega bhai").allowed)
        check("lang_hinglish_wallpaper_allowed", CommandLanguageGate.evaluate("wallpaper lagao").allowed)
        check("lang_hinglish_todo_no_spanish_collision", CommandLanguageGate.evaluate("open to-do list").allowed && CommandLanguageGate.evaluate("isko todo").allowed)
        check("lang_gibberish_still_blocked", !CommandLanguageGate.evaluate("in blorg zorp foo bar baz qux").allowed)

        check("fp_polite_suffix_open", LocalCommandRouter.tryRoute("open YouTube please", snapNormal) == AgentAction.OpenApp("YouTube"))
        check("fp_polite_suffix_hinglish_open", LocalCommandRouter.tryRoute("WhatsApp kholo bhai", snapNormal) == AgentAction.OpenApp("WhatsApp"))
        check("fp_polite_suffix_scroll", LocalCommandRouter.tryRoute("neeche scroll karo yaar", snapNormal) is AgentAction.Swipe)
        check("fp_polite_suffix_back", LocalCommandRouter.tryRoute("wapas jao na", snapNormal) == AgentAction.Global(GlobalActionType.BACK))
        check("fp_open_the_settings", LocalCommandRouter.tryRoute("open the settings", snapNormal) == AgentAction.OpenApp("settings"))
        check("fp_tap_hinglish_ko", LocalCommandRouter.tryRoute("Send ko click karo", snapNormal) is AgentAction.Tap)
        check("fp_type_hinglish_likh_de", (LocalCommandRouter.tryRoute("likh de hello", snapNormal) as? AgentAction.TypeText)?.text == "hello")
        check("fp_type_preserves_trailing_polite", (LocalCommandRouter.tryRoute("type hello bhai", snapNormal) as? AgentAction.TypeText)?.text == "hello bhai")
        check("fp_no_tree_scroll", LocalCommandRouter.tryRouteFastNoTree("neeche scroll karo", 1080, 2400) is AgentAction.Swipe)

        // OpenAI primary transcription model gpt-4o-mini-transcribe succeeds in 1 request, and GPT-5.4 sends reasoning_effort=low + drops on 400
        var oaiPrimaryCalls = 0
        val oaiPrimaryClient = MultiProviderClient(object : HttpTransport {
            override suspend fun execute(request: HttpRequest): HttpResponse {
                oaiPrimaryCalls++
                val payload = String(request.bodyBytes ?: ByteArray(0), Charsets.UTF_8)
                return if (payload.contains("gpt-4o-mini-transcribe")) {
                    HttpResponse(200, """{"text":"YouTube kholo"}""")
                } else {
                    HttpResponse(400, """{"error":"unexpected"}""")
                }
            }
        })
        val oaiPrimaryText = oaiPrimaryClient.transcribeAudio(ProviderConfig(ProviderId.OPENAI, apiKey = "sk-test"), wav)
        check("audio_openai_primary_gpt4o_mini_transcribe_single_hop", oaiPrimaryText == "YouTube kholo" && oaiPrimaryCalls == 1, "text=$oaiPrimaryText calls=$oaiPrimaryCalls")

        val oaiReasoningBodies = mutableListOf<String>()
        val oaiReasoningClient = MultiProviderClient(object : HttpTransport {
            override suspend fun execute(request: HttpRequest): HttpResponse {
                val b = request.body.orEmpty()
                oaiReasoningBodies.add(b)
                return if (b.contains("reasoning_effort")) {
                    HttpResponse(400, """{"error":{"message":"Unsupported parameter: reasoning_effort"}}""")
                } else {
                    HttpResponse(200, """{"choices":[{"message":{"content":"{\"a\":\"done\"}"}}]}""")
                }
            }
        })
        val oaiReasoningRes = oaiReasoningClient.nextAction(
            ProviderConfig(ProviderId.OPENAI, apiKey = "sk-test", model = "gpt-5.4-mini", maxRetries = 0),
            "tap ok",
            richNonSparseSnap,
            emptyList(),
            includeScreenshot = false
        )
        check(
            "openai_sends_low_reasoning_effort_and_falls_back_on_400",
            oaiReasoningRes is AgentAction.Done && oaiReasoningBodies.size == 2 &&
                oaiReasoningBodies[0].contains("\"reasoning_effort\":\"low\"") &&
                !oaiReasoningBodies[1].contains("reasoning_effort"),
            "bodies=$oaiReasoningBodies"
        )

        // OpenRouter Gemini model supports single-hop input_audio + image_url and overrides false unsupported_language ignore
        var orAudioBody = ""
        val orAudioClient = MultiProviderClient(object : HttpTransport {
            override suspend fun execute(request: HttpRequest): HttpResponse {
                orAudioBody = request.body.orEmpty()
                val reply = if (orAudioBody.contains("override_lang_test")) {
                    """{"transcript":"WhatsApp kholo","a":"ignore","reason":"unsupported_language"}"""
                } else {
                    """{"transcript":"YouTube kholo","a":"open","app":"YouTube"}"""
                }
                return HttpResponse(200, """{"choices":[{"message":{"content":"${reply.replace("\"", "\\\"")}"}}]}""")
            }
        })
        check(
            "openrouter_gemini_audio_flags",
            orAudioClient.supportsSilentAudio(ProviderId.OPENROUTER, "google/gemini-3.8-flash") &&
                orAudioClient.supportsSingleHopAudioAction(ProviderId.OPENROUTER, "google/gemini-3.8-flash") &&
                !orAudioClient.supportsSingleHopAudioAction(ProviderId.OPENROUTER, "anthropic/claude-haiku-5.5")
        )
        val orAudioRes = orAudioClient.nextActionFromAudio(
            ProviderConfig(ProviderId.OPENROUTER, apiKey = "sk-or-test", model = "google/gemini-3.8-flash"),
            wav,
            richNonSparseSnap.copy(screenshotJpegBase64 = "ZmFrZQ=="),
            includeScreenshot = true
        )
        check(
            "openrouter_gemini_single_hop_audio_works",
            orAudioRes?.transcript == "YouTube kholo" && orAudioRes.action is AgentAction.OpenApp &&
                orAudioBody.contains("\"type\":\"input_audio\"") && orAudioBody.contains("image_url"),
            "res=$orAudioRes"
        )
        val gemOverrideRes = orAudioClient.nextActionFromAudio(
            ProviderConfig(ProviderId.OPENROUTER, apiKey = "sk-or-test", model = "google/gemini-3.8-flash"),
            wav,
            richNonSparseSnap.copy(packageName = "override_lang_test"),
            includeScreenshot = false
        )
        check(
            "audio_overrides_false_unsupported_language_for_hinglish",
            gemOverrideRes?.transcript == "WhatsApp kholo" && gemOverrideRes.action == null,
            "res=$gemOverrideRes"
        )

        // AgentLoopController reuses precomputedFirstSnapshot screenshot without duplicate captureSnapshot(true)
        var duplicateShotCalls = 0
        var preShotLlmIncluded = false
        AgentLoopController(
            llmClient = object : AgentLlmClient {
                private var step = 0
                override suspend fun nextAction(config: ProviderConfig, command: String, snapshot: ScreenSnapshot, history: List<String>, includeScreenshot: Boolean): AgentAction {
                    if (step++ == 0) {
                        preShotLlmIncluded = includeScreenshot && snapshot.screenshotJpegBase64 == "cHJlX3Nob3Q="
                        return AgentAction.Tap(400, 500, "Search")
                    }
                    return AgentAction.Done()
                }
                override suspend fun testConnection(config: ProviderConfig) = ConnectionTestResult(true, 1L, "ok", config.model)
                override suspend fun listModels(config: ProviderConfig): List<String> = emptyList()
            },
            environment = object : ScreenEnvironment {
                override suspend fun captureSnapshot(includeScreenshot: Boolean): ScreenSnapshot {
                    if (includeScreenshot) duplicateShotCalls++
                    return richNonSparseSnap.copy(screenshotJpegBase64 = if (includeScreenshot) "c3RlcDJfc2hvdA==" else null)
                }
                override suspend fun executeAction(action: AgentAction, settings: SafetySettings): Boolean = true
                override suspend fun requestConfirmation(action: AgentAction, decision: SafetyDecision): Boolean = true
                override fun emitEvent(event: AgentEvent) {}
            }
        ).runCommand(
            rawCommand = "tap search",
            providerConfig = ProviderConfig(ProviderId.OPENAI, apiKey = "k", model = "gpt-5.4-mini"),
            settings = SafetySettings(visionFallbackEnabled = true),
            precomputedFirstAction = null,
            precomputedFirstSnapshot = richNonSparseSnap.copy(screenshotJpegBase64 = "cHJlX3Nob3Q=")
        )
        check("loop_reuses_precomputed_screenshot_step1", preShotLlmIncluded && duplicateShotCalls == 1, "included=$preShotLlmIncluded shotCalls=$duplicateShotCalls")

        // Slide-X affectionate nickname / opening address tests
        val nickHeyOnly = CommandAddressSanitizer.sanitize("Hey Slide-X")
        check("nick_hey_only", nickHeyOnly.isNicknameOnly && nickHeyOnly.command.isEmpty(), "$nickHeyOnly")
        val nickYoOnly = CommandAddressSanitizer.sanitize("Yo, Slide-X!")
        check("nick_yo_only", nickYoOnly.isNicknameOnly && nickYoOnly.command.isEmpty(), "$nickYoOnly")
        val nickAffectionOnly = CommandAddressSanitizer.sanitize("Hey mere pyare Slide-X yaar")
        check("nick_affection_only", nickAffectionOnly.isNicknameOnly && nickAffectionOnly.command.isEmpty(), "$nickAffectionOnly")
        val nickHindiOnly = CommandAddressSanitizer.sanitize("हे स्लाइड एक्स")
        check("nick_hindi_only", nickHindiOnly.isNicknameOnly && nickHindiOnly.command.isEmpty(), "$nickHindiOnly")
        val nickBareOnly = CommandAddressSanitizer.sanitize("Slide-X")
        check("nick_bare_only", nickBareOnly.isNicknameOnly && nickBareOnly.command.isEmpty(), "$nickBareOnly")
        val nickWithOpen = CommandAddressSanitizer.sanitize("Hey Slide-X, open YouTube")
        check("nick_with_open", !nickWithOpen.isNicknameOnly && nickWithOpen.command == "open YouTube", "$nickWithOpen")
        val nickYoCompound = CommandAddressSanitizer.sanitize("Yo SlideX WhatsApp kholo aur Rahul ko message bhejo")
        check("nick_yo_compound", !nickYoCompound.isNicknameOnly && nickYoCompound.command == "WhatsApp kholo aur Rahul ko message bhejo", "$nickYoCompound")
        val nickBareAppOpenPreserve = CommandAddressSanitizer.sanitize("Slide-X kholo")
        check("nick_preserve_app_open", !nickBareAppOpenPreserve.isNicknameOnly && !nickBareAppOpenPreserve.hadNicknamePrefix && nickBareAppOpenPreserve.command == "Slide-X kholo", "$nickBareAppOpenPreserve")
        val nickBareServiceStopPreserve = CommandAddressSanitizer.sanitize("Slide-X band karo")
        check("nick_preserve_service_stop", !nickBareServiceStopPreserve.isNicknameOnly && !nickBareServiceStopPreserve.hadNicknamePrefix && nickBareServiceStopPreserve.command == "Slide-X band karo", "$nickBareServiceStopPreserve")

        check("lang_yo_slidex_allow", CommandLanguageGate.evaluate("Yo Slide-X").allowed)
        check("lang_hey_slidex_open_allow", CommandLanguageGate.evaluate("Hey Slide-X open YouTube").allowed)
        check("router_nick_only_done", LocalCommandRouter.tryRoute("Yo Slide-X", null) is AgentAction.Done)
        val routedHeyOpen = LocalCommandRouter.tryRoute("Hey Slide-X, open YouTube", null)
        check("router_nick_open_youtube", routedHeyOpen is AgentAction.OpenApp && routedHeyOpen.appQuery == "YouTube", "$routedHeyOpen")
        val routedYoScroll = LocalCommandRouter.tryRoute("Yo Slide-X neeche scroll karo", ScreenSnapshot("", "", 1080, 2400, emptyList()))
        check("router_nick_scroll", routedYoScroll is AgentAction.Swipe, "$routedYoScroll")
        check(
            "prompts_include_slidex_nickname_rule",
            PromptBuilder.AUDIO_SYSTEM_PROMPT.contains("nickname_only") &&
                PromptBuilder.SYSTEM_PROMPT.contains("Hey Slide-X")
        )

        var nickLoopLlmCalls = 0
        val nickEvents = mutableListOf<AgentEvent>()
        AgentLoopController(
            llmClient = object : AgentLlmClient {
                override suspend fun nextAction(config: ProviderConfig, command: String, snapshot: ScreenSnapshot, history: List<String>, includeScreenshot: Boolean): AgentAction {
                    nickLoopLlmCalls++
                    return AgentAction.Done()
                }
                override suspend fun testConnection(config: ProviderConfig) = ConnectionTestResult(true, 1L, "ok", config.model)
                override suspend fun listModels(config: ProviderConfig): List<String> = emptyList()
            },
            environment = object : ScreenEnvironment {
                override suspend fun captureSnapshot(includeScreenshot: Boolean): ScreenSnapshot? = null
                override suspend fun executeAction(action: AgentAction, settings: SafetySettings): Boolean = true
                override suspend fun requestConfirmation(action: AgentAction, decision: SafetyDecision): Boolean = true
                override fun emitEvent(event: AgentEvent) { nickEvents.add(event) }
            }
        ).runCommand(
            rawCommand = "Hey Slide-X",
            providerConfig = ProviderConfig(ProviderId.GOOGLE_GEMINI, apiKey = "k", model = "gemini-3.8-flash"),
            settings = SafetySettings()
        )
        check(
            "loop_nickname_only_zero_reaction",
            nickLoopLlmCalls == 0 && nickEvents.lastOrNull() == AgentEvent.Idle,
            "llmCalls=$nickLoopLlmCalls events=$nickEvents"
        )

        // End-to-end hardening tests: in-app open rejections, OpenApp screen fallback, and friendly Invalid API Key errors
        check("router_in_app_open_first_video_to_llm", LocalCommandRouter.tryRoute("open first video", snapNormal) == null)
        check("router_in_app_open_menu_to_llm", LocalCommandRouter.tryRoute("open menu", snapNormal) == null)
        check("router_in_app_open_wifi_to_llm", LocalCommandRouter.tryRoute("open wifi", snapNormal) == null)
        check("router_open_files_still_fast", LocalCommandRouter.tryRoute("open files", snapNormal) == AgentAction.OpenApp("files"))
        check("router_open_photos_still_fast", LocalCommandRouter.tryRoute("open photos", snapNormal) == AgentAction.OpenApp("photos"))

        val displaySnap = ScreenSnapshot(
            packageName = "com.android.settings",
            activityName = "",
            screenWidth = 1080,
            screenHeight = 2400,
            nodes = listOf(ScreenNode(1, "Display", "", "display", "TextView", "com.android.settings", RectBounds(60, 400, 900, 500), true, false, false, false))
        )
        var screenFallbackTapped = false
        AgentLoopController(
            llmClient = object : AgentLlmClient {
                override suspend fun nextAction(config: ProviderConfig, command: String, snapshot: ScreenSnapshot, history: List<String>, includeScreenshot: Boolean): AgentAction {
                    return if (!screenFallbackTapped) AgentAction.Tap(480, 450, "Display") else AgentAction.Done()
                }
                override suspend fun testConnection(config: ProviderConfig) = ConnectionTestResult(true, 1L, "ok", config.model)
                override suspend fun listModels(config: ProviderConfig): List<String> = emptyList()
            },
            environment = object : ScreenEnvironment {
                override suspend fun captureSnapshot(includeScreenshot: Boolean): ScreenSnapshot = displaySnap
                override suspend fun executeAction(action: AgentAction, settings: SafetySettings): Boolean {
                    if (action is AgentAction.Tap) {
                        screenFallbackTapped = true
                        return true
                    }
                    return false
                }
                override suspend fun requestConfirmation(action: AgentAction, decision: SafetyDecision): Boolean = true
                override fun emitEvent(event: AgentEvent) {}
            }
        ).runCommand(
            rawCommand = "open Display",
            providerConfig = ProviderConfig(ProviderId.GOOGLE_GEMINI, apiKey = "k", model = "gemini-3.8-flash"),
            settings = SafetySettings(visionFallbackEnabled = false)
        )
        check("loop_open_falls_back_to_visible_screen_node", screenFallbackTapped)

        val geminiInvalidKeyClient = MultiProviderClient(object : HttpTransport {
            override suspend fun execute(request: HttpRequest): HttpResponse = HttpResponse(
                400,
                """{"error":{"code":400,"message":"API key not valid. Please pass a valid API key."}}"""
            )
        })
        val gemInvalidRes = geminiInvalidKeyClient.testConnection(
            ProviderConfig(ProviderId.GOOGLE_GEMINI, apiKey = "AIzaFakeKey1234567890123456", model = "gemini-3.8-flash")
        )
        check(
            "friendly_invalid_api_key_gemini",
            !gemInvalidRes.ok && gemInvalidRes.message.startsWith("Invalid API key for Google Gemini:") &&
                gemInvalidRes.message.contains("API key not valid"),
            gemInvalidRes.message
        )
        val openAiInvalidRes = errorClient.testConnection(ProviderConfig(ProviderId.OPENAI, apiKey = secretKey, model = "gpt-4.1-mini"))
        check(
            "friendly_invalid_api_key_openai_redacted",
            !openAiInvalidRes.ok && openAiInvalidRes.message.startsWith("Invalid API key for OpenAI:") &&
                !openAiInvalidRes.message.contains(secretKey) && openAiInvalidRes.message.contains("[REDACTED]"),
            openAiInvalidRes.message
        )

        println("ALL $passed COMPREHENSIVE CORE + HTTP + AGENT-LOOP SELF-TESTS PASSED")
    }
}

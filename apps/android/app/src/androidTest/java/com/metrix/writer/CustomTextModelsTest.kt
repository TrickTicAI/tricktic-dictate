@file:Suppress("DEPRECATION")
package com.metrix.writer

import android.test.AndroidTestCase
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/**
 * Added text models, reasoning levels and the two providers added in MW-73.
 * Protocol fixtures exercise production adapters; they are not live-provider evidence.
 */
class CustomTextModelsTest : AndroidTestCase() {
    private lateinit var store: CustomTextModels
    override fun setUp() {
        super.setUp()
        context.getSharedPreferences("custom-text-models", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        store = CustomTextModels(context)
    }
    override fun tearDown() {
        context.getSharedPreferences("custom-text-models", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        super.tearDown()
    }

    private class Response(url: URL, private val status: Int = 200, private val body: String) : HttpURLConnection(url) {
        val sent = ByteArrayOutputStream()
        override fun connect() {}
        override fun disconnect() {}
        override fun usingProxy() = false
        override fun getResponseCode() = status
        override fun getInputStream() = ByteArrayInputStream(body.toByteArray())
        override fun getOutputStream() = sent
    }
    private val chat = "{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":\"Polished text.\"}}]}"

    fun testOpenRouterIdsRequirePublisherAndOthersRejectSlashes() {
        assertTrue(CustomTextModels.wellFormed("openrouter", "mistralai/mistral-medium-3-5"))
        assertFalse(CustomTextModels.wellFormed("openrouter", "mistral-medium"))
        assertFalse(CustomTextModels.wellFormed("openrouter", "mistralai/"))
        assertTrue(CustomTextModels.wellFormed("openai", "gpt-5.6-terra"))
        assertFalse(CustomTextModels.wellFormed("openai", "openai/gpt-5.6"))
        assertFalse(CustomTextModels.wellFormed("openai", "gpt 5"))
        assertFalse(CustomTextModels.wellFormed("openai", "../secrets"))
        assertFalse(CustomTextModels.wellFormed("openai", ""))
        assertFalse(CustomTextModels.wellFormed("openai", "a".repeat(129)))
        assertTrue(CustomTextModels.wellFormed("openai", "a".repeat(128)))
    }

    fun testValidationRejectsDuplicatesBuiltInsAndOverLimit() {
        assertNull(CustomTextModels.validate(listOf(CustomTextModel("openai", "gpt-5.6-terra"))))
        assertNotNull(CustomTextModels.validate(listOf(CustomTextModel("openai", "gpt-6-luna"))))
        assertNotNull(CustomTextModels.validate(listOf(CustomTextModel("openai", "one"), CustomTextModel("openai", "one"))))
        assertNull(CustomTextModels.validate(listOf(CustomTextModel("openai", "one"), CustomTextModel("gemini", "one"))))
        assertNotNull(CustomTextModels.validate((1..CustomTextModels.LIMIT + 1).map { CustomTextModel("openai", "model-$it") }))
        assertNull(CustomTextModels.validate((1..CustomTextModels.LIMIT).map { CustomTextModel("openai", "model-$it") }))
    }

    fun testFormerCustomMistralKeepsOtherModelsAndHasOnePolishingChoice() {
        val models = """[{"provider":"openrouter","model":"mistralai/mistral-small-2603"},{"provider":"openai","model":"custom-text"}]"""
        context.getSharedPreferences("custom-text-models", android.content.Context.MODE_PRIVATE).edit().putString("models", models).commit()
        assertEquals(listOf(CustomTextModel("openai", "custom-text")), store.list())
        assertEquals(1, CloudProviders.cleanupModels(context, "openrouter").count { it == CloudProviders.recommendedPolish })
    }

    fun testAddedModelsSurviveAndUnreadableListReadsEmpty() {
        store.add("openrouter", "acme-labs/atlas-1.2")
        assertEquals(listOf("acme-labs/atlas-1.2"), CustomTextModels(context).forProvider("openrouter").map { it.model })
        assertTrue(CustomTextModels(context).forProvider("openai").isEmpty())
        assertTrue(CloudProviders.cleanupAllowed(context, "openrouter", "acme-labs/atlas-1.2"))
        store.remove("openrouter", "acme-labs/atlas-1.2")
        assertFalse(CloudProviders.cleanupAllowed(context, "openrouter", "acme-labs/atlas-1.2"))
        context.getSharedPreferences("custom-text-models", android.content.Context.MODE_PRIVATE)
            .edit().putString("models", "not json").commit()
        assertTrue(CustomTextModels(context).list().isEmpty())
    }

    fun testReasoningDefaultSendsNothingAndOffMapsToNone() {
        assertNull(CustomTextModels.effort("provider_default"))
        assertEquals("none", CustomTextModels.effort("off"))
        assertEquals("high", CustomTextModels.effort("high"))
    }

    fun testOpenRouterCleanupRoutesWithoutTemperatureOrTokenCap() {
        var connection: Response? = null
        val client = CompatibleCloudClient("openrouter", "fixture-only-secret", setOf("acme-labs/atlas-1.2")) { url ->
            Response(url, body = chat).also { connection = it }
        }
        assertEquals("Polished text.", client.cleanup("acme-labs/atlas-1.2", "hello there", "low", "Fixture polish instructions."))
        val sent = connection!!
        assertEquals("https://openrouter.ai/api/v1/chat/completions", sent.url.toString())
        val body = JSONObject(sent.sent.toString("UTF-8"))
        assertEquals("Fixture polish instructions.", body.getJSONArray("messages").getJSONObject(0).getString("content"))
        assertEquals("latency", body.getJSONObject("provider").getString("sort"))
        assertTrue(body.getJSONObject("provider").getBoolean("require_parameters"))
        assertEquals("low", body.getJSONObject("reasoning").getString("effort"))
        assertFalse(body.has("temperature"))
        assertFalse(body.has("max_tokens"))
    }

    fun testGrokCleanupSendsSharedEffortFieldAndDefaultSendsNone() {
        var connection: Response? = null
        var client = CompatibleCloudClient("grok", "fixture-only-secret") { url -> Response(url, body = chat).also { connection = it } }
        client.cleanup("grok-4.6", "hello there", "medium", "Fixture polish instructions.")
        var body = JSONObject(connection!!.sent.toString("UTF-8"))
        assertEquals("https://api.x.ai/v1/chat/completions", connection!!.url.toString())
        assertEquals("medium", body.getString("reasoning_effort"))
        assertEquals(0, body.getInt("temperature"))
        client = CompatibleCloudClient("grok", "fixture-only-secret") { url -> Response(url, body = chat).also { connection = it } }
        client.cleanup("grok-4.6", "hello there", "provider_default", "Fixture polish instructions.")
        body = JSONObject(connection!!.sent.toString("UTF-8"))
        assertFalse(body.has("reasoning_effort"))
    }

    fun testOpenAiCleanupSendsNoTemperature() {
        // OpenAI's reasoning models refuse temperature 0 unless reasoning is off (measured 2026-12-09).
        for (reasoning in listOf("provider_default", "off", "medium")) {
            var connection: Response? = null
            val client = CompatibleCloudClient("openai", "fixture-only-secret") { url -> Response(url, body = chat).also { connection = it } }
            assertEquals("Polished text.", client.cleanup("gpt-6-luna", "hello there", reasoning, "Fixture polish instructions."))
            val body = JSONObject(connection!!.sent.toString("UTF-8"))
            assertEquals("https://api.openai.com/v1/chat/completions", connection!!.url.toString())
            assertEquals("gpt-6-luna", body.getString("model"))
            assertFalse(body.has("temperature"))
            assertEquals(CustomTextModels.effort(reasoning) != null, body.has("reasoning_effort"))
        }
    }

    fun testRetiredModelsMoveToTheirReplacement() {
        for (model in listOf("whisper-1", "gpt-4o-transcribe", "gpt-4o-mini-transcribe"))
            assertEquals("gpt-transcribe", CloudProviders.currentModel("openai", model))
        assertEquals("openai/gpt-6-luna", CloudProviders.currentChoice("openai/gpt-4.1-mini"))
        assertEquals("off", CloudProviders.currentChoice("off"))
        assertEquals("gemini/gemini-3.8-flash", CloudProviders.currentChoice("gemini/gemini-3.8-flash"))
        val selection = JSONObject().put("provider", "openai").put("model", "whisper-1")
        assertEquals("gpt-transcribe", CloudProviders.currentSelection(selection).getString("model"))
        assertEquals("whisper-1", selection.getString("model"))
        val speech = CloudProviders.get("openai").speech.map { it.id }
        assertEquals(listOf("gpt-transcribe"), speech)
        assertTrue(CloudProviders.get("openai").cleanup.none { it.id == "gpt-4.1-mini" })
    }

    fun testGeminiTranscribeSendsAudioAloneWithLanguageCodes() {
        val reply = "{\"candidates\":[{\"finishReason\":\"STOP\",\"content\":{\"parts\":[{\"audioTranscription\":{\"text\":\"שלום Metrix\"}}]}}]}"
        val audio = File(context.cacheDir, "transcribe-${UUID.randomUUID()}.wav").apply { writeBytes(ByteArray(44 + 32000)) }
        try {
            for ((language, codes) in listOf("he" to listOf("he-IL"), "en" to listOf("en-US"), "mixed" to listOf("he-IL", "en-US"))) {
                var connection: Response? = null
                val client = GeminiClient("fixture-only-secret") { url -> Response(url, body = reply).also { connection = it } }
                val options = JSONObject().put("selection", JSONObject().put("provider", "gemini").put("model", GeminiClient.TRANSCRIBE_MODEL))
                    .put("input_language", language).put("output_language", JSONObject().put("mode", "preserve"))
                    .put("vocabulary", JSONObject().put("hints", org.json.JSONArray().put("Metrix")))
                assertEquals("שלום Metrix", client.transcribeAudio(audio, options))
                assertEquals(DirectCloud.ORIGIN + "/v1beta/models/gemini-3.5-transcribe:generateContent", connection!!.url.toString())
                val sent = JSONObject(connection!!.sent.toString("UTF-8"))
                assertFalse(sent.has("systemInstruction"))
                val parts = sent.getJSONArray("contents").getJSONObject(0).getJSONArray("parts")
                assertEquals(1, parts.length()); assertTrue(parts.getJSONObject(0).has("inlineData"))
                val config = sent.getJSONObject("generationConfig")
                assertFalse(config.has("thinkingConfig")); assertFalse(config.has("temperature"))
                val transcription = config.getJSONObject("audioTranscriptionConfig")
                assertEquals(codes, (0 until transcription.getJSONArray("languageCodes").length()).map { transcription.getJSONArray("languageCodes").getString(it) })
                assertEquals("Metrix", transcription.getJSONArray("customVocabulary").getString(0))
            }
        } finally { audio.delete() }
    }

    fun testGeminiReasoningUsesThinkingFields() {
        val reply = "{\"candidates\":[{\"finishReason\":\"STOP\",\"content\":{\"parts\":[{\"text\":\"Polished text.\"}]}}]}"
        var connection: Response? = null
        var client = GeminiClient("fixture-only-secret") { url -> Response(url, body = reply).also { connection = it } }
        client.cleanup("gemini-3.8-flash", "hello there", "off", "Fixture polish instructions.")
        var sent = JSONObject(connection!!.sent.toString("UTF-8"))
        assertEquals("Fixture polish instructions.", sent.getJSONObject("systemInstruction").getJSONArray("parts").getJSONObject(0).getString("text"))
        var config = sent.getJSONObject("generationConfig")
        assertEquals(0, config.getJSONObject("thinkingConfig").getInt("thinkingBudget"))
        client = GeminiClient("fixture-only-secret") { url -> Response(url, body = reply).also { connection = it } }
        client.cleanup("gemini-3.8-flash", "hello there", "high", "Fixture polish instructions.")
        config = JSONObject(connection!!.sent.toString("UTF-8")).getJSONObject("generationConfig")
        assertEquals("HIGH", config.getJSONObject("thinkingConfig").getString("thinkingLevel"))
        client = GeminiClient("fixture-only-secret") { url -> Response(url, body = reply).also { connection = it } }
        client.cleanup("gemini-3.8-flash", "hello there", "provider_default", "Fixture polish instructions.")
        assertFalse(JSONObject(connection!!.sent.toString("UTF-8")).getJSONObject("generationConfig").has("thinkingConfig"))
    }

    fun testTextOnlyProviderIsNeverADictationEngine() {
        assertFalse(CloudProviders.get("openrouter").transcribes)
        assertTrue(CloudProviders.transcribers.none { it.id == "openrouter" })
        assertTrue(CloudProviders.get("openrouter").note.isNotEmpty())
        // Selecting it as the engine fails even if a key is saved: there is no speech model to run.
        try { DirectCloud(context, "openrouter").select(); fail("A text-only provider must not become the dictation engine.") }
        catch (_: IllegalStateException) {}
    }

    fun testGrokSpeechRefusesNonEnglishBeforeUpload() {
        val store = SessionStore(File(context.cacheDir, "grok-speech-${UUID.randomUUID()}"))
        try {
            val item = store.create("he").also { store.audio(it).appendBytes(ByteArray(640)); store.finishCapture(it, null) }
            val client = CompatibleCloudClient("grok", "fixture-only-secret") { url -> Response(url, body = "{\"text\":\"unused\"}") }
            val options = CompanionPreferences(context).options("grok", "grok-voice-transcribe-2.0", "he")
            try { client.transcribeAudio(store.audio(item), options); fail("Grok speech is published English only.") }
            catch (_: IllegalArgumentException) {}
        } finally { store.directory.deleteRecursively() }
    }
}

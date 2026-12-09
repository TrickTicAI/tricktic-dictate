package com.metrix.writer

import android.app.Instrumentation
import android.os.Bundle
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Debug-only fixture for design screenshots (MW-132): a handful of English, Hebrew and mixed
 * dictations, a small dictionary and a cloud setup, written into an empty debug install.
 * `adb shell am instrument -w com.metrix.writer.debug.test/com.metrix.writer.ScreenshotSeed`
 */
class ScreenshotSeed : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        Thread {
            val result = Bundle()
            try {
                val app = targetContext
                check(app.packageName.endsWith(".debug")) { "Screenshot fixtures go into debug installs only" }
                val store = SessionStore(File(app.filesDir, "recordings"))
                check(store.restore().isEmpty()) { "Use an empty debug install" }
                fun dictation(language: String, seconds: Int, raw: String, polished: String?, pasted: Boolean) {
                    val item = store.create(language)
                    store.audio(item).appendBytes(ByteArray(seconds * 3200) { (it % 97).toByte() })
                    store.finishCapture(item, null)
                    val attempt = JSONObject().put("id", UUID.randomUUID().toString())
                        .put("request", JSONObject().put("idempotency_key", UUID.randomUUID().toString()))
                        .put("status", JSONObject().put("state", "succeeded").put("result", JSONObject().put("transcript", JSONObject().put("raw_text", raw))))
                    polished?.let { attempt.put("cleaned_text", it).put("polish_delivery", JSONObject().put("pasted", pasted).put("original_used", false)) }
                    item.getJSONArray("attempts").put(attempt)
                    store.save(item)
                }
                dictation("en", 14, "hey sam can we move the design review to thursday afternoon i need another day for the android screens",
                    "Hey Sam, can we move the design review to Thursday afternoon? I need another day for the Android screens.", true)
                dictation("he", 9, "תזכורת לקנות חלב ולחם בדרך הביתה", "תזכורת: לקנות חלב ולחם בדרך הביתה.", true)
                dictation("mixed", 21, "the deploy went fine but the CRM שליחה של הודעות still fails on some phones",
                    "The deploy went fine, but the CRM message sending (שליחת הודעות) still fails on some phones.", false)
                dictation("en", 6, "add milk to the shopping list", null, true)
                dictation("en", 33, "notes from the call they want the invoice split into two payments and a draft contract by monday",
                    "Notes from the call: they want the invoice split into two payments, and a draft contract by Monday.", true)
                CompanionPreferences(app).apply {
                    saveDocument(JSONObject()
                        .put("hints", JSONArray().put(JSONObject().put("text", "TrickTic").put("enabled", true))
                            .put(JSONObject().put("text", "Metrix").put("enabled", true)).put(JSONObject().put("text", "שדרוג").put("enabled", true)))
                        .put("corrections", JSONArray().put(JSONObject().put("from", "trick tick").put("to", "TrickTic").put("enabled", true)))
                        .put("snippets", JSONArray().put(JSONObject().put("phrase", "my email").put("text", "hello@example.com").put("enabled", true))))
                    save("openrouter/mistralai/mistral-medium-3-5", "cleaned", "off")
                    saveReliability("off", timeoutMs = 3000L)
                }
                DictationChoice(app).save(false, "base", "en")
                DirectCloud(app).saveKey("fixture-key-not-real"); DirectCloud(app).saveSelection(DirectCloud.DEFAULT_MODEL, "en")
                DirectCloud(app, "openrouter").saveKey("fixture-key-not-real")
                result.putString("result", "PASS")
                finish(0, result)
            } catch (error: Throwable) {
                result.putString("result", "FAIL: ${error.javaClass.simpleName}: ${error.message}")
                finish(1, result)
            }
        }.start()
    }
}

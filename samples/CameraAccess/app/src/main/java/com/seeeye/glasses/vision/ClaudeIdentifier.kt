package com.seeeye.glasses.vision

import android.util.Base64
import android.util.Log
import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.models.messages.Base64ImageSource
import com.anthropic.models.messages.ContentBlockParam
import com.anthropic.models.messages.ImageBlockParam
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.Model
import com.anthropic.models.messages.TextBlockParam
import java.time.Duration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Sends a single JPEG frame to the Claude API and returns a GO / NO-GO
 * decision about the item in view.
 *
 * Gradle: implementation("com.anthropic:anthropic-java:2.34.0")
 * (org.json ships with Android; kotlinx-coroutines you already have.)
 *
 * @param apiKey   Anthropic API key. For the demo, inject from BuildConfig /
 *                 local.properties. Do NOT ship a key in a customer APK —
 *                 route through a backend proxy before external users.
 * @param criteria Plain-English description of what counts as GO vs NO-GO,
 *                 e.g. "GO if the item is a Dell PowerEdge server rail kit,
 *                 part number starting with 770-. NO-GO for anything else."
 */
class ClaudeIdentifier(
    apiKey: String,
    private val criteria: String,
    private val model: Model = Model.CLAUDE_OPUS_4_8,
) {

    enum class Decision { GO, NO_GO }

    data class Result(
        val decision: Decision,
        val item: String,
        val reason: String,
    )

    private val client: AnthropicClient = AnthropicOkHttpClient.builder()
        .apiKey(apiKey)
        // Mobile-friendly cap; the SDK default of 10 minutes is too long to
        // leave a user standing there. Typical round trip is 1-3 seconds.
        .timeout(Duration.ofSeconds(30))
        .build()

    /**
     * Identify the item in [jpeg] and decide GO or NO-GO.
     *
     * Blocking network call wrapped in Dispatchers.IO — safe to call from a
     * viewModelScope coroutine. Throws on network/API errors or if the model
     * response cannot be parsed; catch and surface to the user.
     */
    suspend fun identify(jpeg: ByteArray): Result = withContext(Dispatchers.IO) {
        val imageData = Base64.encodeToString(jpeg, Base64.NO_WRAP)

        val contentBlocks = listOf(
            ContentBlockParam.ofImage(
                ImageBlockParam.builder()
                    .source(
                        Base64ImageSource.builder()
                            .mediaType(Base64ImageSource.MediaType.IMAGE_JPEG)
                            .data(imageData)
                            .build()
                    )
                    .build()
            ),
            ContentBlockParam.ofText(
                TextBlockParam.builder()
                    .text("What is the main item in view, and is it a GO or a NO_GO?")
                    .build()
            ),
        )

        val params = MessageCreateParams.builder()
            .model(model)
            .maxTokens(300)
            .system(buildSystemPrompt())
            .addUserMessageOfBlockParams(contentBlocks)
            .build()

        val response = client.messages().create(params)

        if (response.stopReason().toString().equals("refusal", ignoreCase = true)) {
            throw IdentificationException("Model declined to analyze this image")
        }

        val text = buildString {
            for (block in response.content()) {
                block.text().ifPresent { append(it.text()) }
            }
        }
        Log.d(TAG, "Model response: $text")
        parseResult(text)
    }

    private fun buildSystemPrompt(): String = """
        You are SeeEye, a visual GO/NO-GO checker for smart glasses. The user
        shows you their live camera view and you decide whether the main item
        in view passes their criteria.

        Criteria for this session:
        $criteria

        Respond with ONLY a JSON object, no other text, in exactly this shape:
        {"decision": "GO" or "NO_GO", "item": "<short name of the main item you see>", "reason": "<one short sentence, spoken aloud to the user>"}

        If you cannot see a relevant item clearly, use decision NO_GO with a
        reason like "I can't see the item clearly, try again."
    """.trimIndent()

    private fun parseResult(text: String): Result {
        // The prompt demands bare JSON; tolerate stray prose around it anyway.
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) {
            throw IdentificationException("No JSON in model response: $text")
        }
        val json = JSONObject(text.substring(start, end + 1))
        val decision = when (json.getString("decision").uppercase().replace('-', '_').replace(' ', '_')) {
            "GO" -> Decision.GO
            else -> Decision.NO_GO // fail safe: anything unexpected is a NO-GO
        }
        return Result(
            decision = decision,
            item = json.optString("item", "unknown item"),
            reason = json.optString("reason", ""),
        )
    }

    class IdentificationException(message: String) : Exception(message)

    private companion object {
        const val TAG = "SeeEye:ClaudeIdentifier"
    }
}

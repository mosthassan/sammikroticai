package com.example.domain.ai

import android.util.Log
import androidx.annotation.Keep
import com.example.domain.network.RouterOsTerminalEngine
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

/**
 * Hybrid Arabic -> RouterOS CLI Command Assistant for the Owner-Only Terminal.
 *
 * - Primary cloud path: Firebase AI Logic (`gemini-3.8-flash`) with selective automatic fallback
 *   to `gemini-3.5-flash-lite` via [FirebaseAiModelPolicy].
 * - Instant offline path: deterministic local Arabic intent matcher (works without internet).
 * - SAFETY GUARANTEE: ONLY returns a suggested RouterOS CLI string to populate the input bar —
 *   NEVER executes any command automatically.
 */
object RouterOsTerminalCommandHelper {

    private const val TAG = "RouterOsTerminalHelper"
    private const val CLOUD_TIMEOUT_MS = 22_000L

    @Keep
    data class CommandSuggestion(
        val command: String,
        val explanationAr: String,
        val fromCloud: Boolean,
        val modelUsed: String? = null
    )

    private const val SYSTEM_INSTRUCTION = """
أنت مساعد أوامر MikroTik RouterOS خبير يعمل داخل تيرمينال مالك الشبكة.
مهمتك الوحيدة: تحويل طلب المستخدم العربي إلى أمر RouterOS CLI واحد دقيق وصالح للتنفيذ عبر RouterOS API.

قواعد صارمة:
1. أرجع JSON صالحاً فقط بدون أي نص خارجه أو علامات markdown:
{"command": "<أمر RouterOS بالإنجليزية ASCII فقط>", "explanation_ar": "<شرح عربي مختصر في سطر واحد>"}
2. استخدم صيغة RouterOS CLI القياسية الواضحة مثل:
- /ip hotspot user print where profile=2500
- /ip hotspot active print
- /ip hotspot active remove where user=123456
- /import file-name=cards.rsc
- /system resource print
- /ping address=8.8.8.8 count=4
- /interface print
- /ip dhcp-server lease print where status=bound
- /file print
- /log print
3. ممنوع منعاً باتاً إرجاع أكثر من أمر أو استخدام فواصل منقوطة (;) أو سطور متعددة.
4. يجب أن يكون الحقل command بأحرف ASCII فقط ويبدأ بـ /.
5. إذا كان الطلب يتعلق بميزة خطيرة (مثل reset-configuration أو reboot أو remove بدون شرط)، أرجع الأمر بدقة مع تنبيه واضح في explanation_ar؛ علماً أن التطبيق لن ينفذه تلقائياً وسيضعه فقط في سطر الإدخال.
"""

    /**
     * Generates a RouterOS CLI command suggestion from an Arabic request.
     * Tries cloud AI first (when available), falling back seamlessly to the instant offline engine.
     */
    suspend fun suggestCommand(arabicRequest: String): CommandSuggestion {
        val cleaned = RouterOSCopilotEngine.normalizeDigits(arabicRequest).trim()
        if (cleaned.isBlank()) {
            return CommandSuggestion(
                command = "/system resource print",
                explanationAr = "أمر افتراضي لعرض موارد وحالة الراوتر.",
                fromCloud = false
            )
        }

        val cloudResult = tryCloudSuggestion(cleaned)
        if (cloudResult != null) {
            return cloudResult
        }

        return suggestCommandLocally(cleaned)
    }

    /**
     * Instant offline Arabic-to-RouterOS command generator (zero network dependency).
     */
    fun suggestCommandLocally(arabicRequest: String): CommandSuggestion {
        val normalized = RouterOSCopilotEngine.normalizeDigits(arabicRequest).trim()
        val lower = normalized.lowercase()

        // 1. Import .rsc file
        val rscMatch = Regex("""([A-Za-z0-9._\-]+\.rsc)""", RegexOption.IGNORE_CASE).find(normalized)
        if (rscMatch != null || lower.contains("استيراد") || lower.contains("import")) {
            val fileName = rscMatch?.groupValues?.get(1) ?: "cards.rsc"
            return CommandSuggestion(
                command = "/import file-name=$fileName",
                explanationAr = "استيراد وتنفيذ ملف السكربت $fileName من ملفات الراوتر.",
                fromCloud = false
            )
        }

        // 2. Ping address
        val ipMatch = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}\b""").find(normalized)
        if (lower.contains("بنق") || lower.contains("ping") || lower.contains("بينج") || lower.contains("فحص اتصال")) {
            val target = ipMatch?.value ?: "8.8.8.8"
            val countMatch = Regex("""(?:عدد|مرات|count)\s*[:=]?\s*(\d{1,2})""", RegexOption.IGNORE_CASE).find(normalized)
            val count = countMatch?.groupValues?.get(1) ?: "4"
            return CommandSuggestion(
                command = "/ping address=$target count=$count",
                explanationAr = "اختبار استجابة الاتصال (Ping) إلى $target بعدد $count حزم.",
                fromCloud = false
            )
        }

        // 3. Kick / disconnect active hotspot user
        if ((lower.contains("افصل") || lower.contains("اطرد") || lower.contains("احذف متصل") || lower.contains("ازالة متصل")) &&
            (lower.contains("كرت") || lower.contains("مشترك") || lower.contains("مستخدم") || lower.contains("يوزر"))
        ) {
            val code = extractCodeToken(normalized) ?: "123456"
            return CommandSuggestion(
                command = "/ip hotspot active remove where user=$code",
                explanationAr = "فصل الجلسة النشطة للكرت $code من الهوتسبوت.",
                fromCloud = false
            )
        }

        // 4. Hotspot users by profile (e.g. "اعرض الكروت الفعالة في بروفايل 2500")
        val profileMatch = Regex(
            """(?:بروفايل|باقة|فئة|profile)\s*[:=]?\s*([A-Za-z0-9_\-\.]+)""",
            RegexOption.IGNORE_CASE
        ).find(normalized)
        if (profileMatch != null &&
            (lower.contains("كرت") || lower.contains("كروت") || lower.contains("بطاق") || lower.contains("مستخدم") || lower.contains("user"))
        ) {
            val profile = profileMatch.groupValues[1]
            val onlyActive = lower.contains("فعال") || lower.contains("نشط") || lower.contains("شغال") || lower.contains("غير معطل")
            val cmd = if (onlyActive) {
                "/ip hotspot user print where profile=$profile and disabled=no"
            } else {
                "/ip hotspot user print where profile=$profile"
            }
            return CommandSuggestion(
                command = cmd,
                explanationAr = "عرض كروت الهوتسبوت في البروفايل $profile.",
                fromCloud = false
            )
        }

        // 5. Hotspot active sessions
        if ((lower.contains("متصلين") || lower.contains("المتصلون") || lower.contains("نشطين") || lower.contains("جلسات") || lower.contains("active")) &&
            !lower.contains("dhcp")
        ) {
            return CommandSuggestion(
                command = "/ip hotspot active print",
                explanationAr = "عرض جميع المتصلين النشطين حالياً على الهوتسبوت.",
                fromCloud = false
            )
        }

        // 6. Hotspot profiles
        if (lower.contains("بروفايل") || lower.contains("الباقات") || lower.contains("profiles")) {
            return CommandSuggestion(
                command = "/ip hotspot user profile print",
                explanationAr = "عرض قائمة بروفايلات وباقات الهوتسبوت.",
                fromCloud = false
            )
        }

        // 7. Hotspot users general
        if (lower.contains("الكروت") || lower.contains("كروت") || lower.contains("مستخدمي الهوتسبوت")) {
            return CommandSuggestion(
                command = "/ip hotspot user print",
                explanationAr = "عرض قائمة كروت ومستخدمي الهوتسبوت.",
                fromCloud = false
            )
        }

        // 8. Walled garden
        if (lower.contains("مجاني") || lower.contains("walled") || lower.contains("جاردن")) {
            return CommandSuggestion(
                command = "/ip hotspot walled-garden print",
                explanationAr = "عرض المواقع المفتوحة مجاناً في Walled Garden.",
                fromCloud = false
            )
        }

        // 9. DHCP leases
        if (lower.contains("dhcp") || lower.contains("توزيع") || lower.contains("عناوين ip")) {
            return CommandSuggestion(
                command = "/ip dhcp-server lease print where status=bound",
                explanationAr = "عرض عناوين DHCP الموزعة حالياً.",
                fromCloud = false
            )
        }

        // 10. VLANs / Interfaces
        if (lower.contains("فيلان") || lower.contains("vlan")) {
            return CommandSuggestion(
                command = "/interface vlan print",
                explanationAr = "عرض واجهات الـ VLAN وحالتها.",
                fromCloud = false
            )
        }
        if (lower.contains("منافذ") || lower.contains("واجهات") || lower.contains("interface") || lower.contains("بورت")) {
            return CommandSuggestion(
                command = "/interface print",
                explanationAr = "عرض جميع المنافذ والواجهات وحالة التشغيل.",
                fromCloud = false
            )
        }

        // 11. Files
        if (lower.contains("ملفات") || lower.contains("ملف") || lower.contains("file")) {
            return CommandSuggestion(
                command = "/file print",
                explanationAr = "عرض الملفات المخزنة على ذاكرة الراوتر.",
                fromCloud = false
            )
        }

        // 12. Logs
        if (lower.contains("سجل") || lower.contains("السجلات") || lower.contains("لوق") || lower.contains("log")) {
            return CommandSuggestion(
                command = "/log print",
                explanationAr = "عرض سجل أحداث النظام (Log).",
                fromCloud = false
            )
        }

        // 13. Queues / bandwidth
        if (lower.contains("كيوز") || lower.contains("queue") || lower.contains("السرعات")) {
            return CommandSuggestion(
                command = "/queue simple print",
                explanationAr = "عرض قواعد تحديد السرعة (Simple Queues).",
                fromCloud = false
            )
        }

        // 14. Firewall / NAT
        if (lower.contains("فايروول") || lower.contains("firewall") || lower.contains("جدار")) {
            return CommandSuggestion(
                command = "/ip firewall filter print",
                explanationAr = "عرض قواعد جدار الحماية (Firewall Filter).",
                fromCloud = false
            )
        }
        if (lower.contains("nat") || lower.contains("نات")) {
            return CommandSuggestion(
                command = "/ip firewall nat print",
                explanationAr = "عرض قواعد الترجمة (NAT).",
                fromCloud = false
            )
        }

        // 15. Routes / IP addresses
        if (lower.contains("راوت") || lower.contains("توجيه") || lower.contains("route")) {
            return CommandSuggestion(
                command = "/ip route print",
                explanationAr = "عرض جدول التوجيه (IP Routes).",
                fromCloud = false
            )
        }

        // 16. Reboot (NEVER auto-executed — placed in input bar and still gated by "أوافق")
        if (lower.contains("اعادة تشغيل") || lower.contains("إعادة تشغيل") || lower.contains("رسترت") || lower.contains("reboot")) {
            return CommandSuggestion(
                command = "/system reboot",
                explanationAr = "تنبيه: أمر إعادة تشغيل الراوتر (يتطلب تأكيداً صريحاً قبل التنفيذ).",
                fromCloud = false
            )
        }

        // 17. System resource / CPU / RAM / uptime default
        return CommandSuggestion(
            command = "/system resource print",
            explanationAr = "عرض موارد الراوتر (المعالج، الذاكرة، مدة التشغيل، الإصدار).",
            fromCloud = false
        )
    }

    private suspend fun tryCloudSuggestion(arabicRequest: String): CommandSuggestion? = withContext(Dispatchers.IO) {
        try {
            // Sanitize any accidental secrets/tokens before sending to cloud AI
            val safeQuery = RouterOsTerminalEngine.sanitizeCommandForHistory(arabicRequest)
            var usedModel = FirebaseAiModelPolicy.PRIMARY_MODEL
            val responseText = withTimeout(CLOUD_TIMEOUT_MS) {
                FirebaseAiModelPolicy.executeWithFallback(
                    tag = TAG,
                    primaryModel = FirebaseAiModelPolicy.PRIMARY_MODEL,
                    fallbackModel = FirebaseAiModelPolicy.FALLBACK_MODEL,
                    onFallback = { _, toModel, _ -> usedModel = toModel }
                ) { modelName ->
                    usedModel = modelName
                    val model = Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
                        modelName = modelName,
                        generationConfig = generationConfig {
                            temperature = 0.1f
                            maxOutputTokens = 256
                        },
                        systemInstruction = content { text(SYSTEM_INSTRUCTION) }
                    )
                    model.generateContent("الطلب العربي: $safeQuery").text.orEmpty()
                }
            }
            parseCloudJson(responseText, usedModel)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Cloud command helper unavailable, using instant offline engine: ${e.message}")
            null
        }
    }

    internal fun parseCloudJson(rawText: String, modelUsed: String?): CommandSuggestion? {
        val trimmed = rawText.trim()
        if (trimmed.isBlank()) return null

        val jsonStart = trimmed.indexOf('{')
        val jsonEnd = trimmed.lastIndexOf('}')
        if (jsonStart < 0 || jsonEnd <= jsonStart) return null

        return runCatching {
            val obj = JSONObject(trimmed.substring(jsonStart, jsonEnd + 1))
            val cmd = obj.optString("command", "")
                .replace("\r", " ")
                .replace("\n", " ")
                .substringBefore(';')
                .trim()
            val explanation = obj.optString("explanation_ar", "").trim()
                .ifBlank { "تم تحويل الطلب إلى أمر RouterOS جاهز للمراجعة والتنفيذ." }

            if (cmd.isBlank() || !cmd.startsWith("/")) return@runCatching null
            // Ensure strictly ASCII command output
            if (cmd.any { it.code > 127 }) return@runCatching null

            CommandSuggestion(
                command = cmd,
                explanationAr = explanation,
                fromCloud = true,
                modelUsed = modelUsed
            )
        }.getOrNull()
    }

    private fun extractCodeToken(text: String): String? {
        val match = Regex("""(?:كرت|يوزر|user|كود)\s*[:=]?\s*([A-Za-z0-9_\-]{3,24})""", RegexOption.IGNORE_CASE).find(text)
        if (match != null) return match.groupValues[1]
        return Regex("""\b\d{4,12}\b""").find(text)?.value
    }
}

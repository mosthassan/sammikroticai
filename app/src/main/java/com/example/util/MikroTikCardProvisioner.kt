package com.example.util

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.example.data.card.CardBatch
import com.example.data.card.CardInjectionTarget
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * MikroTik Hotspot & User Manager Script & Provisioning Engine.
 * Generates RouterOS .rsc scripts, exports files, and formats batch commands.
 */
object MikroTikCardProvisioner {

    /**
     * Generates a complete, fault-tolerant RouterOS .rsc script dynamically mapped
     * to the target engine (Hotspot or User Manager v6/v7) and SaaS Plan Object.
     */
    fun generateRouterOsScript(
        batch: CardBatch,
        userManagerMajorVersion: Int = 7,
        customerName: String = "admin"
    ): String {
        if (batch.injectionTarget == CardInjectionTarget.USER_MANAGER) {
            return generateUserManagerScript(
                batch = batch,
                routerOsMajorVersion = userManagerMajorVersion,
                customerName = customerName
            )
        }

        val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        val formattedDate = dateFormat.format(Date(batch.createdAt))
        val plan = batch.getEffectivePlan()
        val sb = StringBuilder()

        sb.appendLine("# ================================================================")
        sb.appendLine("# SamMikrotik Dynamic SaaS Hotspot Batch #${batch.batchNumber}")
        sb.appendLine("# Batch Title: ${batch.batchTitle}")
        sb.appendLine("# Plan: ${plan.name} | Profile: ${plan.profileName}")
        sb.appendLine("# Quota: ${if (plan.dataQuotaMb > 0) "${plan.dataQuotaMb} MB" else "Unlimited"} | Uptime Limit: ${if (plan.uptimeHours > 0) "${plan.uptimeHours} Hours" else "Unlimited"}")
        sb.appendLine("# Total Cards: ${batch.cardCount} | Generated At: $formattedDate")
        sb.appendLine("# ================================================================")
        sb.appendLine()

        val comment = escapeRsc(batch.technicalMikrotikComment)
        val quotaParam = if (plan.dataQuotaMb > 0) "limit-bytes-total=${plan.dataQuotaMb * 1048576L} " else ""
        val uptimeParam = if (plan.uptimeHours > 0) "limit-uptime=${plan.uptimeHours}h " else ""
        val profileParam = escapeRsc(plan.profileName)

        for (card in batch.cards) {
            val u = escapeRsc(card.username)
            val p = escapeRsc(card.password)
            sb.appendLine(":do { /ip hotspot user add name=\"$u\" password=\"$p\" profile=\"$profileParam\" $quotaParam$uptimeParam server=all comment=\"$comment\" } on-error={}")
        }

        sb.appendLine()
        sb.appendLine("# Log batch import to RouterOS system log")
        sb.appendLine(":log info \"[SamMikrotik] Injected Batch #${batch.batchNumber} (${batch.cardCount} cards) for profile '$profileParam'\"")
        sb.appendLine("# End of SamMikrotik Script")

        return sb.toString()
    }

    /**
     * Copies the .rsc script directly to system clipboard
     */
    fun copyScriptToClipboard(
        context: Context,
        batch: CardBatch,
        userManagerMajorVersion: Int = 7,
        customerName: String = "admin"
    ): Boolean {
        return runCatching {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
            if (clipboard != null) {
                val script = generateRouterOsScript(
                    batch = batch,
                    userManagerMajorVersion = userManagerMajorVersion,
                    customerName = customerName
                )
                val clip = android.content.ClipData.newPlainText("RouterOS Script", script)
                clipboard.setPrimaryClip(clip)
                true
            } else {
                false
            }
        }.getOrDefault(false)
    }

    /**
     * Generates User Manager commands for RouterOS v7 (`/user-manager`) or v6 (`/tool user-manager`)
     * with automatic profile binding (`user-profile add` on v7 / `create-and-activate-profile` on v6).
     */
    fun generateUserManagerScript(
        batch: CardBatch,
        routerOsMajorVersion: Int = 6,
        customerName: String = "admin"
    ): String {
        val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        val formattedDate = dateFormat.format(Date(batch.createdAt))
        val plan = batch.getEffectivePlan()
        val comment = escapeRsc(batch.technicalMikrotikComment)
        val profileParam = escapeRsc(plan.profileName)
        val safeCustomer = customerName.trim().ifBlank { "admin" }.let(::escapeRsc)
        val isV7 = routerOsMajorVersion >= 7
        val sb = StringBuilder()

        sb.appendLine("# ================================================================")
        sb.appendLine("# SamMikrotik User Manager (${if (isV7) "RouterOS v7" else "RouterOS v6"}) Batch #${batch.batchNumber}")
        sb.appendLine("# Plan: ${plan.name} | Profile: ${plan.profileName}")
        sb.appendLine("# Total Cards: ${batch.cardCount} | Generated At: $formattedDate")
        sb.appendLine("# ================================================================")
        sb.appendLine()

        if (isV7) {
            sb.appendLine("/user-manager user")
            for (card in batch.cards) {
                val u = escapeRsc(card.username)
                val p = escapeRsc(card.password)
                sb.appendLine(":do { add name=\"$u\" password=\"$p\" comment=\"$comment\" } on-error={}")
            }
            sb.appendLine()
            sb.appendLine("/user-manager user-profile")
            for (card in batch.cards) {
                val u = escapeRsc(card.username)
                sb.appendLine(":do { add user=\"$u\" profile=\"$profileParam\" } on-error={}")
            }
        } else {
            sb.appendLine("/tool user-manager user")
            for (card in batch.cards) {
                val u = escapeRsc(card.username)
                val p = escapeRsc(card.password)
                sb.appendLine("add username=\"$u\" password=\"$p\" customer=$safeCustomer comment=\"$comment\"")
                sb.appendLine(":do { create-and-activate-profile [find username=\"$u\"] customer=$safeCustomer profile=\"$profileParam\" } on-error={}")
            }
        }

        sb.appendLine()
        sb.appendLine(":log info \"[SamMikrotik] Injected User Manager Batch #${batch.batchNumber} (${batch.cardCount} cards) for profile '$profileParam'\"")
        sb.appendLine("# End of SamMikrotik User Manager Script")
        return sb.toString()
    }

    /**
     * Generates a rollback script to safely remove all users from this specific batch
     */
    fun generateRemovalScript(
        batch: CardBatch,
        userManagerMajorVersion: Int = 7
    ): String {
        val comment = escapeRsc(batch.technicalMikrotikComment)
        val removeCmd = when (batch.injectionTarget) {
            CardInjectionTarget.USER_MANAGER -> {
                if (userManagerMajorVersion >= 7) {
                    "/user-manager user remove [find comment=\"$comment\"]"
                } else {
                    "/tool user-manager user remove [find comment=\"$comment\"]"
                }
            }
            CardInjectionTarget.HOTSPOT -> {
                "/ip hotspot user remove [find comment=\"$comment\"]"
            }
        }
        return """
            # ================================================================
            # SamMikrotik Rollback Script for Batch #${batch.batchNumber}
            # ================================================================
            $removeCmd
            :log warning "[SamMikrotik] Removed all cards for Batch #${batch.batchNumber}"
        """.trimIndent()
    }

    /**
     * Saves the .rsc script to private cache/files and returns a shareable File
     */
    fun saveScriptToFile(
        context: Context,
        batch: CardBatch,
        userManagerMajorVersion: Int = 7,
        customerName: String = "admin"
    ): File {
        val plan = batch.getEffectivePlan()
        val dir = File(context.cacheDir, "mikrotik_scripts").apply { mkdirs() }
        val targetTag = if (batch.injectionTarget == CardInjectionTarget.USER_MANAGER) {
            "um_v$userManagerMajorVersion"
        } else {
            "hs"
        }
        val safeProfile = plan.profileName.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "default" }
        val filename = "sammikrotik_${targetTag}_batch_${batch.batchNumber}_${safeProfile}.rsc"
        val file = File(dir, filename)

        val script = generateRouterOsScript(
            batch = batch,
            userManagerMajorVersion = userManagerMajorVersion,
            customerName = customerName
        )
        FileOutputStream(file).use { out ->
            out.write(script.toByteArray(Charsets.UTF_8))
        }

        return file
    }

    /**
     * Shares the .rsc file via Android Sharesheet
     */
    fun shareScriptFile(
        context: Context,
        batch: CardBatch,
        userManagerMajorVersion: Int = 7,
        customerName: String = "admin"
    ) {
        val file = saveScriptToFile(
            context = context,
            batch = batch,
            userManagerMajorVersion = userManagerMajorVersion,
            customerName = customerName
        )
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

        val targetLabel = if (batch.injectionTarget == CardInjectionTarget.USER_MANAGER) {
            "اليوزرمانجر (v$userManagerMajorVersion)"
        } else {
            "الهوتسبوت"
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "سكربت ميكروتك $targetLabel - دفعة كروت #${batch.batchNumber}")
            putExtra(Intent.EXTRA_TEXT, "مرفق سكربت شحن كروت الميكروتك ($targetLabel) دفعة رقم #${batch.batchNumber} (${batch.cardCount} كرت)")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        context.startActivity(Intent.createChooser(intent, "مشاركة سكربت الميكروتك عبر"))
    }

    private fun escapeRsc(value: String): String {
        return value.replace("\\", "\\\\").replace("\"", "\\\"")
    }
}

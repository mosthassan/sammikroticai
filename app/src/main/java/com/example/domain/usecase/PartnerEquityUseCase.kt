package com.example.domain.usecase

import com.example.core.ledger.PartnerDividendSpec
import com.example.core.model.CurrencyCode
import com.example.core.model.Money
import com.example.core.model.EquityShareMode
import com.example.core.model.ExchangeRate
import com.example.core.model.RateZone
import com.example.data.ledger.LedgerWriter
import com.example.data.local.AppDatabase
import com.example.data.local.entity.DocumentEntity
import com.example.data.local.entity.OrganizationEntity
import com.example.data.local.entity.PartyEntity
import com.example.data.network.NetworkConfig
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode

data class PartnerEquityReportItem(
    val partnerId: String,
    val partnerName: String,
    val phone: String,
    val historicalCapitalMinor: Long,
    val currentAccountBalanceMinor: Long,
    val equityBasisPoints: Int, // e.g. 5000 = 50.00%
    val sharePercentText: String,
    val profitShareMinor: Long = 0L,
    val totalDrawingsMinor: Long = 0L,
    val availableProfitForWithdrawalMinor: Long = profitShareMinor - totalDrawingsMinor
) {
    val isOverdrawnOnProfit: Boolean
        get() = availableProfitForWithdrawalMinor < 0L

    val overdrawnAmountMinor: Long
        get() = if (availableProfitForWithdrawalMinor < 0L) -availableProfitForWithdrawalMinor else 0L
}

data class PartnerEquitySummary(
    val mode: EquityShareMode,
    val totalHistoricalCapitalMinor: Long,
    val totalPartnersCount: Int,
    val isFixedAgreedValid: Boolean,
    val validationMessage: String?,
    val partners: List<PartnerEquityReportItem>
)

data class PartnerWeight(
    val partnerId: String,
    val partnerName: String,
    val weight: Long
)

class PartnerEquityUseCase(
    private val db: AppDatabase,
    private val ledgerWriter: LedgerWriter? = null
) {
    /**
     * Retrieves the current organization's equity share mode.
     */
    suspend fun getEquityShareMode(): EquityShareMode {
        val org = db.organizationDao().getOrganizationSync()
        return EquityShareMode.fromString(org?.equityShareMode)
    }

    /**
     * Updates the organization's equity share mode.
     */
    suspend fun setEquityShareMode(mode: EquityShareMode) {
        val org = db.organizationDao().getOrganizationSync()
        if (org != null) {
            db.organizationDao().updateEquityShareMode(org.id, mode.name)
        } else {
            db.organizationDao().insertOrganization(
                OrganizationEntity(
                    id = "DEFAULT_ORG",
                    name = "",
                    equityShareMode = mode.name
                )
            )
        }
    }

    companion object {
        fun formatBasisPoints(bps: Int): String {
            val bd = BigDecimal(bps).divide(BigDecimal(100), 2, RoundingMode.HALF_UP)
            return "${bd.toPlainString()}%"
        }
    }

    /**
     * Validates that fixed agreed partner equity shares equal 100.00% (10,000 basis points).
     * Throws IllegalStateException if invalid.
     */
    fun validateFixedAgreedShares(partners: List<PartyEntity>) {
        val activePartners = partners.filter { it.isPartner && it.isActive }
        require(activePartners.isNotEmpty()) { "يجب وجود شريك نشط واحد على الأقل للتحقق من نسب الملكية" }

        val totalBps = activePartners.sumOf { it.equityPercentageBasisPoints }
        if (totalBps != 10000) {
            val totalPctStr = formatBasisPoints(totalBps)
            throw IllegalStateException(
                "مجموع نسب الشركاء المتفق عليها يجب أن يساوي 100.00% (10,000 نقطة أساس) بالضبط. المجموع الحالي: $totalPctStr ($totalBps نقطة أساس)"
            )
        }
    }

    /**
     * Generates a complete report of all active partners with historical capital and equity percentages
     * evaluated according to the active EquityShareMode.
     */
    suspend fun getEquitySummary(): PartnerEquitySummary {
        val mode = getEquityShareMode()
        val allPartners = db.partyDao().getPartnersSync().filter { it.isActive }
        val totalHistoricalCapital = db.journalDao().getTotalCapitalBalanceSync()

        var isFixedValid = true
        var validationMsg: String? = null

        if (mode == EquityShareMode.FIXED_AGREED) {
            val totalBps = allPartners.sumOf { it.equityPercentageBasisPoints }
            if (totalBps != 10000) {
                isFixedValid = false
                val totalPctStr = formatBasisPoints(totalBps)
                validationMsg = "مجموع نسب الشركاء الحالية هو $totalPctStr ويجب أن يكون 100.00%"
            }
        }

        val partnerCapitals = allPartners.associate { partner ->
            partner.id to db.journalDao().getPartnerCapitalBalanceSync(partner.id)
        }
        val unclosedNetProfit = db.journalDao().getUnclosedNominalBalance(null)
        val partnerWeights = allPartners.map { partner ->
            val capital = partnerCapitals[partner.id] ?: 0L
            val weight = when (mode) {
                EquityShareMode.DERIVED_FROM_CAPITAL -> {
                    if (totalHistoricalCapital > 0L) capital.coerceAtLeast(0L)
                    else partner.equityPercentageBasisPoints.toLong().coerceAtLeast(1L)
                }
                EquityShareMode.FIXED_AGREED -> {
                    partner.equityPercentageBasisPoints.toLong().coerceAtLeast(1L)
                }
            }
            PartnerWeight(partner.id, partner.name, weight)
        }
        val unclosedProfitSharesByPartner = calculateSignedHareNiemeyerShares(
            totalProfitOrLossMinor = unclosedNetProfit,
            partnerWeights = partnerWeights
        )

        val items = allPartners.map { partner ->
            val capital = partnerCapitals[partner.id] ?: 0L
            val current = db.journalDao().getPartnerCurrentBalanceSync(partner.id)
            val distributedDividends = db.journalDao().getPartnerCurrentDividendsInRange(partner.id, null, null)
            val unclosedShare = unclosedProfitSharesByPartner[partner.id] ?: 0L
            val totalProfitShare = distributedDividends + unclosedShare
            val totalDrawings = db.journalDao().getPartnerCurrentDrawingsInRange(partner.id, null, null).coerceAtLeast(0L)
            val availableProfit = totalProfitShare - totalDrawings

            val bps = when (mode) {
                EquityShareMode.DERIVED_FROM_CAPITAL -> {
                    if (totalHistoricalCapital > 0L) {
                        ((capital * 10000L) / totalHistoricalCapital).toInt()
                    } else 0
                }
                EquityShareMode.FIXED_AGREED -> {
                    partner.equityPercentageBasisPoints
                }
            }

            val pctFormatted = formatBasisPoints(bps)

            PartnerEquityReportItem(
                partnerId = partner.id,
                partnerName = partner.name,
                phone = partner.phone,
                historicalCapitalMinor = capital,
                currentAccountBalanceMinor = current,
                equityBasisPoints = bps,
                sharePercentText = pctFormatted,
                profitShareMinor = totalProfitShare,
                totalDrawingsMinor = totalDrawings,
                availableProfitForWithdrawalMinor = availableProfit
            )
        }

        return PartnerEquitySummary(
            mode = mode,
            totalHistoricalCapitalMinor = totalHistoricalCapital,
            totalPartnersCount = allPartners.size,
            isFixedAgreedValid = isFixedValid,
            validationMessage = validationMsg,
            partners = items
        )
    }

    /**
     * Signed Largest Remainder (Hare-Niemeyer) allocation supporting positive profit, zero, and net loss (< 0).
     * Guarantees sum of allocated shares == totalProfitOrLossMinor down to 1 minor unit.
     */
    fun calculateSignedHareNiemeyerShares(
        totalProfitOrLossMinor: Long,
        partnerWeights: List<PartnerWeight>
    ): Map<String, Long> {
        if (partnerWeights.isEmpty()) return emptyMap()
        if (totalProfitOrLossMinor == 0L) {
            return partnerWeights.associate { it.partnerId to 0L }
        }
        val normalizedWeights = partnerWeights.map {
            it.copy(weight = it.weight.coerceAtLeast(0L))
        }
        val effectiveWeights = if (normalizedWeights.sumOf { it.weight } > 0L) {
            normalizedWeights
        } else {
            partnerWeights.map { it.copy(weight = 1L) }
        }
        val isLoss = totalProfitOrLossMinor < 0L
        val absBig = BigInteger.valueOf(totalProfitOrLossMinor).abs()
        val totalWeight = effectiveWeights.sumOf { it.weight }
        val totalWeightBig = BigInteger.valueOf(totalWeight)

        val quotas = LongArray(effectiveWeights.size)
        val remainders = Array(effectiveWeights.size) { BigInteger.ZERO }
        for (i in effectiveWeights.indices) {
            val prod = absBig.multiply(BigInteger.valueOf(effectiveWeights[i].weight))
            quotas[i] = prod.divide(totalWeightBig).toLong()
            remainders[i] = prod.remainder(totalWeightBig)
        }

        val allocatedSum = quotas.sum()
        val shortfall = absBig.subtract(BigInteger.valueOf(allocatedSum)).toInt()
        val sortedIndices = effectiveWeights.indices.sortedWith(
            compareByDescending<Int> { remainders[it] }
                .thenBy { effectiveWeights[it].partnerId }
        )
        val extra = BooleanArray(effectiveWeights.size)
        for (i in 0 until shortfall.coerceIn(0, effectiveWeights.size)) {
            extra[sortedIndices[i]] = true
        }

        return effectiveWeights.mapIndexed { idx, pw ->
            val shareAbs = quotas[idx] + if (extra[idx]) 1L else 0L
            pw.partnerId to if (isLoss) -shareAbs else shareAbs
        }.toMap()
    }

    /**
     * Largest Remainder Method (Hare-Niemeyer Method) for Profit Distribution:
     * Computes integer quotas with zero rounding residue down to 1 Rial.
     */
    fun calculateHareNiemeyerDistribution(
        totalProfitMinor: Long,
        partnerWeights: List<PartnerWeight>
    ): List<PartnerDividendSpec> {
        require(totalProfitMinor > 0L) { "مبلغ الأرباح المراد توزيعه يجب أن يكون موجباً" }
        require(partnerWeights.isNotEmpty()) { "قائمة الشركاء فارغة" }

        val totalWeight = partnerWeights.sumOf { it.weight }
        require(totalWeight > 0L) { "إجمالي أوزان/حصص الشركاء يجب أن يكون أكبر من الصفر" }

        val totalProfitBig = BigInteger.valueOf(totalProfitMinor)
        val totalWeightBig = BigInteger.valueOf(totalWeight)

        data class IntermediateShare(
            val partner: PartnerWeight,
            val integerQuota: Long,
            val remainder: Long
        )

        val intermediates = partnerWeights.map { pw ->
            val product = totalProfitBig.multiply(BigInteger.valueOf(pw.weight))
            val quotient = product.divide(totalWeightBig).toLong()
            val rem = product.remainder(totalWeightBig).toLong()
            IntermediateShare(pw, quotient, rem)
        }

        val allocatedSum = intermediates.sumOf { it.integerQuota }
        val shortfall = (totalProfitMinor - allocatedSum).toInt()
        check(shortfall >= 0 && shortfall < partnerWeights.size) {
            "فشل حساب الباقي في طريقة أكبر البواقي: $shortfall"
        }

        // Rank by remainder descending, tie-break by partnerId for determinism
        val sortedIndices = intermediates.indices.sortedWith(
            compareByDescending<Int> { intermediates[it].remainder }
                .thenBy { intermediates[it].partner.partnerId }
        )

        val extraUnits = BooleanArray(intermediates.size)
        for (i in 0 until shortfall) {
            extraUnits[sortedIndices[i]] = true
        }

        val finalShares = intermediates.mapIndexed { idx, item ->
            val finalAmount = item.integerQuota + if (extraUnits[idx]) 1L else 0L
            PartnerDividendSpec(
                partnerPartyId = item.partner.partnerId,
                partnerName = item.partner.partnerName,
                amountMinor = finalAmount
            )
        }

        // Strict Invariant: Sum of shares == totalProfitMinor down to 1 Rial
        val finalSum = finalShares.sumOf { it.amountMinor }
        check(finalSum == totalProfitMinor) {
            val formattedFinal = Money(finalSum, CurrencyCode.YER).format()
            val formattedTotal = Money(totalProfitMinor, CurrencyCode.YER).format()
            "خلل في قاعدة اتزان توزيع الأرباح (Hare-Niemeyer): المجموع الموزع ($formattedFinal) لا يطابق المطلوب ($formattedTotal)"
        }

        return finalShares
    }

    /**
     * Executes the profit distribution workflow:
     * 1. Resolves partner shares based on the active equity mode.
     * 2. Computes the Hare-Niemeyer exact distribution.
     * 3. Posts the dividend journal entry (DR 3301 Retained Earnings, CR 3201 Partner Current Accounts in YER).
     */
    suspend fun executeProfitDistribution(
        fiscalYear: Int,
        dateEpochDay: Long,
        totalProfitMinor: Long,
        notes: String = ""
    ): DocumentEntity {
        val writer = ledgerWriter ?: error("LedgerWriter is required to execute profit distribution")
        val mode = getEquityShareMode()
        val allPartners = db.partyDao().getPartnersSync().filter { it.isActive }
        require(allPartners.isNotEmpty()) { "لا يوجد شركاء نشطون مسجلون لتوزيع الأرباح" }

        val weights = when (mode) {
            EquityShareMode.DERIVED_FROM_CAPITAL -> {
                allPartners.map { p ->
                    val cap = db.journalDao().getPartnerCapitalBalanceSync(p.id)
                    PartnerWeight(p.id, p.name, cap)
                }
            }
            EquityShareMode.FIXED_AGREED -> {
                validateFixedAgreedShares(allPartners)
                allPartners.map { p ->
                    PartnerWeight(p.id, p.name, p.equityPercentageBasisPoints.toLong())
                }
            }
        }

        val shares = calculateHareNiemeyerDistribution(totalProfitMinor, weights)
            .filter { it.amountMinor > 0L }
        require(shares.isNotEmpty()) { "لا توجد حصص موجبة صالحة لتوزيع الأرباح" }
        return writer.distributeDividends(
            totalDividendMinor = totalProfitMinor,
            partnerShares = shares,
            fiscalYear = fiscalYear,
            dateEpochDay = dateEpochDay,
            notes = notes
        )
    }

    /**
     * Resolves the default exchange rate for a partner capital contribution
     * based on currency, active rate zone, and network configuration.
     */
    suspend fun resolveContributionRate(
        currency: CurrencyCode,
        dateEpochDay: Long,
        rateZone: RateZone = RateZone.DEFAULT,
        networkConfig: NetworkConfig? = null,
        resolver: ExchangeRateResolver? = null
    ): Long {
        if (currency == CurrencyCode.FUNCTIONAL) return ExchangeRate.SCALE_MICROS
        val effectiveResolver = resolver ?: ExchangeRateResolver(db)
        return when (currency) {
            CurrencyCode.USD -> {
                if (networkConfig != null && rateZone == networkConfig.rateZone && networkConfig.defaultUsdRateMicros > 0L) {
                    networkConfig.defaultUsdRateMicros
                } else {
                    effectiveResolver.resolveOrNull(CurrencyCode.USD, dateEpochDay, rateZone)?.rateMicros
                        ?: if (rateZone == RateZone.ADEN) 1_600_000_000L else 535_000_000L
                }
            }
            CurrencyCode.SAR -> {
                if (networkConfig != null && rateZone == networkConfig.rateZone && networkConfig.defaultSarRateMicros > 0L) {
                    networkConfig.defaultSarRateMicros
                } else {
                    effectiveResolver.resolveOrNull(CurrencyCode.SAR, dateEpochDay, rateZone)?.rateMicros
                        ?: if (rateZone == RateZone.ADEN) 420_000_000L else 140_500_000L
                }
            }
            else -> {
                effectiveResolver.resolveOrNull(currency, dateEpochDay, rateZone)?.rateMicros
                    ?: ExchangeRate.SCALE_MICROS
            }
        }
    }
}

package com.grepho.cozydoubling.data.remote

import android.app.Activity
import com.grepho.cozydoubling.BuildConfig
import com.grepho.cozydoubling.core.billing.BillingRepository
import com.grepho.cozydoubling.core.billing.SubscriptionOfferings
import com.grepho.cozydoubling.core.billing.SubscriptionPackage
import com.grepho.cozydoubling.core.profile.ProfileRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString

/**
 * Fallback billing used when no RevenueCat key is configured (local development, JVM tests).
 * Real purchases go through [com.grepho.cozydoubling.data.billing.RevenueCatBillingRepository].
 * Debug builds simulate purchases against a development backend; otherwise no packages are
 * offered, so the Shop hides Supporter passes. Release builds cannot be packaged without the key.
 */
class RemoteBillingRepository(
    private val apiClient: ApiClient,
    private val profileRepository: ProfileRepository,
    private val simulatePurchases: Boolean = BuildConfig.DEBUG
) : BillingRepository {

    // Product IDs are the server catalog's pass `iap_id`s (the live RevenueCat IDs, backend/app/seed.py):
    // the Shop only shows a pass whose `iap_id` matches a package here.
    private val samplePackages = listOf(
        SubscriptionPackage(
            identifier = "monthly_supporter",
            productId = "cozy_supporter:monthly",
            formattedPrice = "$4.99"
        ),
        SubscriptionPackage(
            identifier = "yearly_supporter",
            productId = "cozy_supporter:yearly",
            formattedPrice = "$39.99"
        ),
        SubscriptionPackage(
            identifier = "lifetime_supporter",
            productId = "cozy_supporter_lifetime",
            formattedPrice = "$79.99"
        )
    )

    private val _offerings = MutableStateFlow<SubscriptionOfferings?>(
        SubscriptionOfferings(availablePackages = if (simulatePurchases) samplePackages else emptyList())
    )
    override val offerings: StateFlow<SubscriptionOfferings?> = _offerings.asStateFlow()

    override suspend fun purchase(activity: Activity, productId: String): Boolean {
        if (!simulatePurchases) return false
        val body = apiClient.json.encodeToString(SyncSubscriptionRequestDto(isSupporter = true))
        val result = apiClient.post("/api/subscriptions/sync", body) { }
        profileRepository.refreshProfile()
        return result.isSuccess
    }

    override suspend fun restorePurchases(): Boolean {
        // The server re-checks the entitlement; report what it decided instead of always "success".
        profileRepository.syncRestoredPurchases()
        return profileRepository.profile.value?.isSupporter == true
    }
}

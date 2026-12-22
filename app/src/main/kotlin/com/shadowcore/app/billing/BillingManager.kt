package com.shadowcore.app.billing

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.android.billingclient.api.*
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Optional Google Play Billing manager for one-time supporter unlock.
 * Core virtualization features are not gated behind premium.
 */
@Singleton
class BillingManager @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : PurchasesUpdatedListener {

    companion object {
        private const val TAG = "BillingManager"
        private const val PREFS_NAME = "billing_cache"
        private const val KEY_IS_PREMIUM = "is_premium"
        private const val MAX_RETRY_DELAY_MS = 30_000L
        const val PREMIUM_PRODUCT_ID = "shadowcore_premium_lifetime"
    }

    private val prefs by lazy { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    private val mainHandler = Handler(Looper.getMainLooper())
    private var retryDelayMs = 1_000L
    private var isDestroyed = false

    private val _isPremium = MutableStateFlow(false)
    val isPremium: StateFlow<Boolean> = _isPremium.asStateFlow()

    private val _premiumPrice = MutableStateFlow<String?>(null)
    val premiumPrice: StateFlow<String?> = _premiumPrice.asStateFlow()

    private val _purchaseInProgress = MutableStateFlow(false)
    val purchaseInProgress: StateFlow<Boolean> = _purchaseInProgress.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private var billingClient: BillingClient? = null
    private var productDetails: ProductDetails? = null
    private var currentActivity: Activity? = null

    fun initialize() {
        isDestroyed = false
        _isPremium.value = prefs.getBoolean(KEY_IS_PREMIUM, false)

        if (billingClient == null) {
            billingClient = BillingClient.newBuilder(context)
                .setListener(this)
                .enablePendingPurchases(
                    PendingPurchasesParams.newBuilder()
                        .enableOneTimeProducts()
                        .build()
                )
                .build()
        }
        startConnection()
    }

    private fun startConnection() {
        if (isDestroyed) return
        val client = billingClient ?: return
        if (client.isReady) return

        client.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                    retryDelayMs = 1_000L
                    _lastError.value = null
                    queryPurchases()
                    queryProductDetails()
                } else {
                    _lastError.value = "Billing unavailable: ${result.debugMessage}"
                }
            }

            override fun onBillingServiceDisconnected() {
                if (isDestroyed) return
                val delay = retryDelayMs
                retryDelayMs = (retryDelayMs * 2).coerceAtMost(MAX_RETRY_DELAY_MS)
                Log.w(TAG, "Billing disconnected — retrying in ${delay}ms")
                mainHandler.postDelayed({ startConnection() }, delay)
            }
        })
    }

    fun setActivity(activity: Activity?) {
        currentActivity = activity
    }

    override fun onPurchasesUpdated(result: BillingResult, purchases: List<Purchase>?) {
        _purchaseInProgress.value = false
        when (result.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                purchases?.forEach(::handlePurchase)
                _lastError.value = null
            }
            BillingClient.BillingResponseCode.USER_CANCELED -> {
                _lastError.value = null
            }
            else -> {
                _lastError.value = result.debugMessage.ifBlank { "Purchase failed (code ${result.responseCode})" }
            }
        }
    }

    fun launchPurchaseFlow(): Boolean {
        val activity = currentActivity ?: run {
            _lastError.value = "No active window available for checkout."
            return false
        }
        val details = productDetails ?: run {
            _lastError.value = "Store product not available (sideloaded builds have no Play Store catalog)."
            return false
        }
        val client = billingClient?.takeIf { it.isReady } ?: run {
            startConnection()
            _lastError.value = "Reconnecting to Play Billing…"
            return false
        }

        val params = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(
                listOf(
                    BillingFlowParams.ProductDetailsParams.newBuilder()
                        .setProductDetails(details)
                        .build()
                )
            )
            .build()

        _purchaseInProgress.value = true
        val launchResult = client.launchBillingFlow(activity, params)
        if (launchResult.responseCode != BillingClient.BillingResponseCode.OK) {
            _purchaseInProgress.value = false
            _lastError.value = launchResult.debugMessage.ifBlank { "Unable to start purchase flow." }
            return false
        }
        return true
    }

    fun restorePurchases(onComplete: ((Boolean) -> Unit)? = null) {
        val client = billingClient?.takeIf { it.isReady }
        if (client == null) {
            startConnection()
            onComplete?.invoke(false)
            return
        }
        queryPurchases(onComplete)
    }

    fun destroy() {
        isDestroyed = true
        mainHandler.removeCallbacksAndMessages(null)
        billingClient?.endConnection()
        billingClient = null
        currentActivity = null
    }

    private fun queryProductDetails() {
        val productList = listOf(
            QueryProductDetailsParams.Product.newBuilder()
                .setProductId(PREMIUM_PRODUCT_ID)
                .setProductType(BillingClient.ProductType.INAPP)
                .build()
        )
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(productList)
            .build()

        billingClient?.queryProductDetailsAsync(params) { _, detailsList ->
            detailsList.firstOrNull()?.let { details ->
                productDetails = details
                _premiumPrice.value = details.oneTimePurchaseOfferDetails?.formattedPrice
            }
        }
    }

    private fun queryPurchases(onComplete: ((Boolean) -> Unit)? = null) {
        val client = billingClient ?: run {
            onComplete?.invoke(false)
            return
        }
        client.queryPurchasesAsync(
            QueryPurchasesParams.newBuilder()
                .setProductType(BillingClient.ProductType.INAPP)
                .build()
        ) { result, purchases ->
            if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                val owned = purchases.any {
                    it.products.contains(PREMIUM_PRODUCT_ID) &&
                        it.purchaseState == Purchase.PurchaseState.PURCHASED
                }
                updatePremiumCache(owned)
                onComplete?.invoke(owned)
            } else {
                onComplete?.invoke(false)
            }
        }
    }

    private fun handlePurchase(purchase: Purchase) {
        when (purchase.purchaseState) {
            Purchase.PurchaseState.PURCHASED -> {
                updatePremiumCache(true)
                if (!purchase.isAcknowledged) {
                    val params = AcknowledgePurchaseParams.newBuilder()
                        .setPurchaseToken(purchase.purchaseToken)
                        .build()
                    billingClient?.acknowledgePurchase(params) { /* acknowledged */ }
                }
            }
            Purchase.PurchaseState.PENDING -> {
                _lastError.value = "Purchase pending confirmation."
            }
            else -> Unit
        }
    }

    private fun updatePremiumCache(value: Boolean) {
        _isPremium.value = value
        prefs.edit().putBoolean(KEY_IS_PREMIUM, value).apply()
    }
}

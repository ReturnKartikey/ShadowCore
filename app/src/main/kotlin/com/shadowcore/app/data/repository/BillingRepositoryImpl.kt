package com.shadowcore.app.data.repository

import com.shadowcore.app.billing.BillingManager
import com.shadowcore.app.domain.repository.BillingRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.suspendCancellableCoroutine
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

@Singleton
class BillingRepositoryImpl @Inject constructor(
    private val billingManager: BillingManager,
) : BillingRepository {

    override val isPremium: Flow<Boolean> = billingManager.isPremium

    override suspend fun launchPurchaseFlow(): Boolean {
        return billingManager.launchPurchaseFlow()
    }

    override suspend fun restorePurchases(): Boolean = suspendCancellableCoroutine { cont ->
        billingManager.restorePurchases { restored ->
            if (cont.isActive) cont.resume(restored)
        }
    }

    override suspend fun getPremiumPrice(): String? {
        return billingManager.premiumPrice.value
    }
}

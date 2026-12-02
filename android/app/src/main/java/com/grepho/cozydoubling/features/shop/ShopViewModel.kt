package com.grepho.cozydoubling.features.shop

import com.grepho.cozydoubling.R
import android.app.Activity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.grepho.cozydoubling.core.billing.BillingRepository
import com.grepho.cozydoubling.core.di.ServiceLocator
import com.grepho.cozydoubling.core.economy.EconomyRepository
import com.grepho.cozydoubling.core.profile.ProfileRepository
import com.grepho.cozydoubling.ui.theme.CozyPalettes
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ShopViewModel(
    private val economyRepository: EconomyRepository = ServiceLocator.economyRepository,
    private val billingRepository: BillingRepository = ServiceLocator.billingRepository,
    private val profileRepository: ProfileRepository = ServiceLocator.profileRepository
) : ViewModel() {

    val items: StateFlow<List<ShopItemUiState>> = combine(
        economyRepository.shopItems,
        billingRepository.offerings
    ) { rawItems, offerings ->
        val availablePackages = offerings?.availablePackages ?: emptyList()

        rawItems.mapNotNull { item ->
            if (item is ShopItemUiState.Pass) {
                // Only offer passes that the store can actually sell right now.
                val pkg = availablePackages.find { it.productId == item.iapId } ?: return@mapNotNull null
                item.copy(priceString = pkg.formattedPrice)
            } else item
        }.let { hydratedList ->
            val themes = hydratedList.filterIsInstance<ShopItemUiState.Theme>()
            val passes = hydratedList.filterIsInstance<ShopItemUiState.Pass>()
                .sortedBy { pass ->
                    when {
                        pass.name.contains("Monthly", ignoreCase = true) -> 1
                        pass.name.contains("Yearly", ignoreCase = true) -> 2
                        pass.name.contains("Lifetime", ignoreCase = true) -> 3
                        else -> 4
                    }
                }

            val finalResult = mutableListOf<ShopItemUiState>()
            if (passes.isNotEmpty()) {
                finalResult.add(ShopItemUiState.SupporterSection(passes))
            }
            finalResult.addAll(themes)
            finalResult
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val isSupporter: StateFlow<Boolean> = profileRepository.profile
        .map { it?.isSupporter ?: false }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = false
        )

    /** Every theme, each with the one thing its button does ([THEME-01]). */
    val themeCards: StateFlow<List<ThemeCardUi>> = combine(
        economyRepository.shopItems,
        profileRepository.profile
    ) { items, profile ->
        ThemeShelfPresenter.present(
            items = items,
            defaultTheme = DEFAULT_THEME,
            equippedThemeId = profile?.equippedThemeId,
            isSupporter = profile?.isSupporter ?: false,
            leaves = profile?.leaves ?: 0
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** Applies an owned theme; System Default clears the equipped theme. */
    fun onUseClicked(themeId: String) {
        viewModelScope.launch {
            ThemeActions.use(economyRepository, themeId)
            profileRepository.refreshProfile()
        }
    }

    /** Buys a theme with Leaves and, when that worked, applies it straight away ([SHOP-02]). */
    fun onBuyWithLeavesClicked(itemId: String, onFailed: () -> Unit = {}) {
        viewModelScope.launch {
            if (!ThemeActions.buyAndUse(economyRepository, itemId)) onFailed()
            profileRepository.refreshProfile()
        }
    }

    private companion object {
        val DEFAULT_THEME = ShopItemUiState.Theme(
            id = ThemeShelfPresenter.DEFAULT_THEME_ID,
            name = "System Default",
            isPremium = false,
            isOwned = true,
            palette = CozyPalettes.SystemDefault,
            leafPrice = 0
        )
    }

    fun onBuyWithCashClicked(activity: Activity, itemId: String, onResult: (messageRes: Int) -> Unit) {
        viewModelScope.launch {
            val currentItems = items.value
            val pass = currentItems.filterIsInstance<ShopItemUiState.SupporterSection>()
                .firstOrNull()?.passes?.find { it.id == itemId } ?: return@launch

            val success = billingRepository.purchase(activity, pass.iapId)
            if (success) {
                onResult(R.string.shop_purchase_success)
                repeat(2) {
                    delay(500)
                    profileRepository.refreshProfile()
                }
            } else {
                onResult(R.string.shop_purchase_failed)
            }
        }
    }
}

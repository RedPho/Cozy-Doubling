package com.grepho.cozydoubling.features.shop

import androidx.compose.ui.graphics.Color
import com.grepho.cozydoubling.core.economy.EconomyRepository
import com.grepho.cozydoubling.core.theming.ThemePalette

// Represents the user's current subscription/supporter status

/**
 * A full color role palette for a theme.
 * This is intentionally the SAME shape used both to (a) apply the theme
 * in the real app and (b) render the shop preview mockup. There is no
 * separate "preview color" concept — a theme cannot look different in
 * the shop than it does once equipped, by construction.
 *
 * These fields are exactly the MaterialTheme.colorScheme roles this
 * codebase reads, audited via `grep -r "MaterialTheme.colorScheme\."`
 * across the whole app (Shop, Room, Friends, Journey, Inventory,
 * Summary, Home, Settings, CozyTopBar):
 *   - primary / onPrimary            -> HomePage CTA button (solid fill)
 *   - primaryContainer/onPrimaryContainer -> avatars (Room, Friends, Journey, Summary)
 *   - secondaryContainer/onSecondaryContainer -> badges/chips (Shop, Journey)
 *   - surfaceVariant / onSurfaceVariant -> cards, sheets, subtitles (everywhere)
 *   - onSurface -> body text (Room task list)
 *   - background -> screen background (Scaffold default, all screens)
 *
 * NOT included on purpose: `error`. Delete/destructive actions
 * (SettingsPage) intentionally keep a fixed, non-themed error color —
 * a "Delete Account" button shouldn't get softer just because someone
 * bought a pastel theme. Define error once in the app's base theme,
 * not per-theme in the backend.
 *
 * If a new screen reads a role not listed here, add it before shipping
 * any theme that would leave that screen with an undefined color.
 */



sealed class ShopItemUiState {
    abstract val id: String
    abstract val name: String
    abstract val isPremium: Boolean
    abstract val isOwned: Boolean

    data class Theme(
        override val id: String,
        override val name: String,
        override val isPremium: Boolean,
        override val isOwned: Boolean,
        val palette: ThemePalette,
        val leafPrice: Int,
        val isEquipped: Boolean = false
    ) : ShopItemUiState()

    data class Pass(
        override val id: String,
        override val name: String,
        override val isPremium: Boolean,
        override val isOwned: Boolean,
        val iapId: String,
        val priceString: String // e.g. "$4.99"
    ) : ShopItemUiState()

    data class SupporterSection(
        val passes: List<Pass>
    ) : ShopItemUiState() {
        override val id: String = "supporter_section"
        override val name: String = "Supporter"
        override val isPremium: Boolean = true
        override val isOwned: Boolean = false
    }
}
/** What the one button on a theme card does ([THEME-01], [SHOP-02]). */
sealed class ThemeAction {
    /** This theme is applied right now. */
    object InUse : ThemeAction()

    /** Owned (or unlocked by Supporter): apply it. */
    object Use : ThemeAction()

    /** Can be bought with Leaves right now; buying also applies it. */
    data class Buy(val price: Int) : ThemeAction()

    /** Costs more Leaves than the balance. */
    data class NeedLeaves(val price: Int, val missing: Int) : ThemeAction()

    /** Only with an active Supporter pass. */
    object GetSupporter : ThemeAction()
}

data class ThemeCardUi(val theme: ShopItemUiState.Theme, val action: ThemeAction)

/**
 * One list of themes where each can be seen, bought and used, replacing the old Shop + Inventory split.
 *
 * Order: the theme in use, other owned themes (System Default first), themes to buy with Leaves
 * (cheapest first), then Supporter-only themes.
 */
object ThemeShelfPresenter {
    const val DEFAULT_THEME_ID = "system_default"

    fun present(
        items: List<ShopItemUiState>,
        defaultTheme: ShopItemUiState.Theme,
        equippedThemeId: String?,
        isSupporter: Boolean,
        leaves: Long
    ): List<ThemeCardUi> {
        val equipped = equippedThemeId?.takeIf { it.isNotBlank() } ?: DEFAULT_THEME_ID
        val themes = listOf(defaultTheme) +
            items.filterIsInstance<ShopItemUiState.Theme>().filter { it.id != DEFAULT_THEME_ID }

        fun owned(theme: ShopItemUiState.Theme) =
            theme.id == DEFAULT_THEME_ID || theme.isOwned || (theme.isPremium && isSupporter)

        val cards = themes.map { theme ->
            val action = when {
                theme.id == equipped && owned(theme) -> ThemeAction.InUse
                owned(theme) -> ThemeAction.Use
                theme.isPremium -> ThemeAction.GetSupporter
                leaves >= theme.leafPrice -> ThemeAction.Buy(theme.leafPrice)
                else -> ThemeAction.NeedLeaves(theme.leafPrice, (theme.leafPrice - leaves).toInt())
            }
            ThemeCardUi(theme.copy(isOwned = owned(theme), isEquipped = action == ThemeAction.InUse), action)
        }

        return cards.sortedWith(
            compareBy<ThemeCardUi>(
                { rank(it.action) },
                { if (it.theme.id == DEFAULT_THEME_ID) 0 else 1 },
                { if (it.action is ThemeAction.Buy || it.action is ThemeAction.NeedLeaves) it.theme.leafPrice else 0 }
            )
        )
    }

    private fun rank(action: ThemeAction): Int = when (action) {
        ThemeAction.InUse -> 0
        ThemeAction.Use -> 1
        is ThemeAction.Buy, is ThemeAction.NeedLeaves -> 2
        ThemeAction.GetSupporter -> 3
    }
}

/** The two things a theme button can do, kept out of the view model so they can be tested directly. */
object ThemeActions {
    /** Applies an owned theme; System Default clears the equipped theme. Returns false if it failed. */
    suspend fun use(economy: EconomyRepository, themeId: String): Boolean = try {
        if (themeId == ThemeShelfPresenter.DEFAULT_THEME_ID) economy.unequipTheme() else economy.equipTheme(themeId)
        true
    } catch (e: Exception) {
        e.printStackTrace()
        false
    }

    /** Buys with Leaves, then applies it. Nothing is applied when the purchase was refused. */
    suspend fun buyAndUse(economy: EconomyRepository, themeId: String): Boolean {
        val bought = try {
            economy.purchaseWithLeaves(themeId)
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
        return bought && use(economy, themeId)
    }
}

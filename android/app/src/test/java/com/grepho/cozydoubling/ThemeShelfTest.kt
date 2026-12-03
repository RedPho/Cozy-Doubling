package com.grepho.cozydoubling

import com.grepho.cozydoubling.data.fake.FakeAppContainer
import com.grepho.cozydoubling.features.shop.ShopItemUiState
import com.grepho.cozydoubling.features.shop.ThemeAction
import com.grepho.cozydoubling.features.shop.ThemeActions
import com.grepho.cozydoubling.features.shop.ThemeShelfPresenter
import com.grepho.cozydoubling.ui.theme.CozyPalettes
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** [THEME-01], [SHOP-01], [SHOP-02]: one Themes tab where every theme can be seen, bought and used. */
class ThemeShelfTest {

    private fun theme(id: String, price: Int = 0, premium: Boolean = false, owned: Boolean = false) =
        ShopItemUiState.Theme(
            id = id, name = id, isPremium = premium, isOwned = owned,
            palette = CozyPalettes.SystemDefault, leafPrice = price
        )

    private val default = theme(ThemeShelfPresenter.DEFAULT_THEME_ID, owned = true)
    private val pass = ShopItemUiState.SupporterSection(emptyList())

    private val catalog = listOf(
        pass,
        theme(ThemeShelfPresenter.DEFAULT_THEME_ID),   // the server lists it too; it must not show twice
        theme("forest", price = 3000),
        theme("peach", price = 100),
        theme("velvet", premium = true),
        theme("owned_one", price = 500, owned = true),
    )

    private fun shelf(equipped: String? = null, supporter: Boolean = false, leaves: Long = 0) =
        ThemeShelfPresenter.present(catalog, default, equipped, supporter, leaves)

    private fun actions(equipped: String? = null, supporter: Boolean = false, leaves: Long = 0) =
        shelf(equipped, supporter, leaves).associate { it.theme.id to it.action }

    @Test
    fun everyThemeHasOneClearAction() {
        assertEquals(
            mapOf(
                "system_default" to ThemeAction.InUse,
                "owned_one" to ThemeAction.Use,
                "peach" to ThemeAction.Buy(100),
                "forest" to ThemeAction.NeedLeaves(price = 3000, missing = 2850),
                "velvet" to ThemeAction.GetSupporter,
            ),
            actions(leaves = 150)
        )
    }

    @Test
    fun orderIsFixedDefaultThenCheapestLeafThemesThenSupporter() {
        val order = listOf("system_default", "peach", "owned_one", "forest", "velvet")
        // Using, owning, the balance or a Supporter Pass never moves a card.
        assertEquals(order, shelf(leaves = 150).map { it.theme.id })
        assertEquals(order, shelf(equipped = "owned_one", leaves = 150).map { it.theme.id })
        assertEquals(order, shelf(equipped = "forest", leaves = 5000).map { it.theme.id })
        assertEquals(order, shelf(equipped = "velvet", supporter = true).map { it.theme.id })
        val afterBuyingPeach = ThemeShelfPresenter.present(
            catalog.map { if (it is ShopItemUiState.Theme && it.id == "peach") it.copy(isOwned = true) else it },
            default, "peach", false, 50
        )
        assertEquals(order, afterBuyingPeach.map { it.theme.id })
    }

    @Test
    fun systemDefaultIsAlwaysThereOnceAndInUseWhenNothingIsEquipped() {
        val ids = shelf().map { it.theme.id }
        assertEquals(1, ids.count { it == "system_default" })
        assertEquals(ThemeAction.InUse, actions(equipped = null)["system_default"])
        assertEquals(ThemeAction.InUse, actions(equipped = "")["system_default"])
        assertEquals(ThemeAction.Use, actions(equipped = "owned_one")["system_default"])
    }

    @Test
    fun supporterUnlocksPremiumThemesForUse() {
        assertEquals(ThemeAction.GetSupporter, actions(supporter = false)["velvet"])
        assertEquals(ThemeAction.Use, actions(supporter = true)["velvet"])
        assertEquals(ThemeAction.InUse, actions(equipped = "velvet", supporter = true)["velvet"])
        // A premium theme still marked as equipped after the pass expired is not shown as in use.
        assertEquals(ThemeAction.GetSupporter, actions(equipped = "velvet", supporter = false)["velvet"])
    }

    @Test
    fun exactBalanceCanBuyOneLeafShortCannot() {
        assertEquals(ThemeAction.Buy(100), actions(leaves = 100)["peach"])
        assertEquals(ThemeAction.NeedLeaves(price = 100, missing = 1), actions(leaves = 99)["peach"])
    }

    @Test
    fun cardsCarryOwnedAndInUseFlagsForTheUi() {
        val cards = shelf(equipped = "owned_one").associateBy { it.theme.id }
        assertTrue(cards.getValue("owned_one").theme.isEquipped)
        assertFalse(cards.getValue("system_default").theme.isEquipped)
        assertTrue(cards.getValue("system_default").theme.isOwned)
        assertFalse(cards.getValue("peach").theme.isOwned)
    }

    // ── Buy and use through the fake repositories ───────────────────────────

    @Test
    fun buyingAppliesTheThemeAndUsingDefaultClearsIt() = runBlocking {
        val container = FakeAppContainer()  // starts with 150 Leaves
        val economy = container.economyRepository
        val profile = container.profileRepository

        assertTrue(ThemeActions.buyAndUse(economy, "theme_peach_blossom"))
        assertEquals("theme_peach_blossom", profile.profile.value?.equippedThemeId)
        assertEquals(50L, profile.profile.value?.leaves)

        assertTrue(ThemeActions.use(economy, ThemeShelfPresenter.DEFAULT_THEME_ID))
        assertEquals(null, profile.profile.value?.equippedThemeId)
    }

    @Test
    fun aRefusedPurchaseAppliesNothingAndCostsNothing() = runBlocking {
        val container = FakeAppContainer()
        val economy = container.economyRepository
        val profile = container.profileRepository

        // Premium themes cannot be bought with Leaves.
        assertFalse(ThemeActions.buyAndUse(economy, "theme_midnight_velvet"))
        assertEquals(null, profile.profile.value?.equippedThemeId)
        assertEquals(150L, profile.profile.value?.leaves)

        // Not enough Leaves for a second Peach Blossom-priced theme after spending 100.
        assertTrue(ThemeActions.buyAndUse(economy, "theme_peach_blossom"))
        assertFalse(economy.purchaseWithLeaves("does_not_exist"))
        assertEquals(50L, profile.profile.value?.leaves)
    }
}

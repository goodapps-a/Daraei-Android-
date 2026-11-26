package com.example.widget

import com.example.R
import com.example.widget.ui.AssetIconResolver
import org.junit.Assert.assertEquals
import org.junit.Test

class AssetIconResolverTest {

    @Test
    fun resolvesMajorCurrenciesGoldAndCryptoIcons() {
        assertEquals(R.drawable.ic_asset_usd, AssetIconResolver.resolveDrawableRes("USD", "دلار آمریکا"))
        assertEquals(R.drawable.ic_asset_usdt, AssetIconResolver.resolveDrawableRes("USDT", "تتر"))
        assertEquals(R.drawable.ic_asset_gold, AssetIconResolver.resolveDrawableRes("18", "طلای ۱۸ عیار"))
        assertEquals(R.drawable.ic_asset_btc, AssetIconResolver.resolveDrawableRes("BTC", "بیت‌کوین"))
        assertEquals(R.drawable.ic_asset_sol, AssetIconResolver.resolveDrawableRes("SOL", "سولانا"))
        assertEquals(R.drawable.ic_asset_eur, AssetIconResolver.resolveDrawableRes("EUR", "یورو"))
        assertEquals(R.drawable.ic_asset_eth, AssetIconResolver.resolveDrawableRes("ETH", "اتریوم"))
        assertEquals(R.drawable.ic_asset_gbp, AssetIconResolver.resolveDrawableRes("GBP", "پوند انگلیس"))
        assertEquals(R.drawable.ic_asset_try, AssetIconResolver.resolveDrawableRes("TRY", "لیر ترکیه"))
        assertEquals(R.drawable.ic_asset_cad, AssetIconResolver.resolveDrawableRes("CAD", "دلار کانادا"))
        assertEquals(R.drawable.ic_asset_default, AssetIconResolver.resolveDrawableRes("XYZ", "ارز دیگر"))
    }
}

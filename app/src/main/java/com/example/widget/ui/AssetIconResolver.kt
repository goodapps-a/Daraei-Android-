package com.example.widget.ui

import androidx.annotation.DrawableRes
import com.example.R

/**
 * Resolves a matching recognizable icon drawable for every currency, gold/coin, or crypto asset
 * displayed in widgets and configuration pickers.
 */
object AssetIconResolver {

    @DrawableRes
    fun resolveDrawableRes(symbol: String?, name: String? = null, id: String? = null): Int {
        val normalized = listOfNotNull(symbol, id, name)
            .joinToString(" ")
            .lowercase()

        return when {
            normalized.contains("usdt") || normalized.contains("تتر") -> R.drawable.ic_asset_usdt
            normalized.contains("usd") || normalized.contains("دلار آمریکا") || normalized.contains("دلار امریکا") -> R.drawable.ic_asset_usd
            normalized.contains("eur") || normalized.contains("یورو") -> R.drawable.ic_asset_eur
            normalized.contains("gbp") || normalized.contains("پوند") -> R.drawable.ic_asset_gbp
            normalized.contains("cad") || normalized.contains("کانادا") -> R.drawable.ic_asset_cad
            normalized.contains("try") || normalized.contains("لیر") -> R.drawable.ic_asset_try
            normalized.contains("btc") || normalized.contains("بیت") -> R.drawable.ic_asset_btc
            normalized.contains("eth") || normalized.contains("اتریوم") -> R.drawable.ic_asset_eth
            normalized.contains("sol") || normalized.contains("سولانا") -> R.drawable.ic_asset_sol
            normalized.contains("gold") || normalized.contains("طلا") || normalized.contains("سکه") ||
                normalized.contains("18") || normalized.contains("۱۸") || normalized.contains("xau") -> R.drawable.ic_asset_gold
            else -> R.drawable.ic_asset_default
        }
    }
}

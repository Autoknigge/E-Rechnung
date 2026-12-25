package de.autoknigge.erechnung

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams

/**
 * Vollversion („Pro“): Jahresabo oder Einmalkauf über Google Play.
 * Kostenlos: 5 Belege pro Monat, ein Unternehmen. Vollversion: alles unbegrenzt, ohne Banner.
 * Nicht über Google Play installierte Versionen (eigene Testbuilds) sind nie beschränkt.
 */
object Pro {
    const val SUB_ID = "pro_jahr"
    const val ONCE_ID = "pro_einmal"
    const val FREE_PER_MONTH = 5
    const val FALLBACK_SUB = "59 € pro Jahr"
    const val FALLBACK_ONCE = "149 € einmalig"

    private const val PREFS = "pro"
    private var client: BillingClient? = null
    private var subDetails: ProductDetails? = null
    private var onceDetails: ProductDetails? = null
    var onChange: (() -> Unit)? = null

    /** Wurde die App über Google Play installiert? Nur dann gelten die Beschränkungen. */
    private fun fromPlay(ctx: Context): Boolean = try {
        val installer = if (Build.VERSION.SDK_INT >= 30) ctx.packageManager.getInstallSourceInfo(ctx.packageName).installingPackageName
        else @Suppress("DEPRECATION") ctx.packageManager.getInstallerPackageName(ctx.packageName)
        installer == "com.android.vending"
    } catch (e: Exception) { false }

    fun isPro(ctx: Context): Boolean = !fromPlay(ctx) || ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("pro", false)

    /** Für die Anzeige: aktiv durch Kauf, durch Testinstallation oder nicht aktiv. */
    fun status(ctx: Context): String = when {
        !fromPlay(ctx) -> "Testinstallation, nichts beschränkt"
        isPro(ctx) -> "Vollversion aktiv"
        else -> "Kostenlose Version"
    }

    fun subPrice(): String = subDetails?.subscriptionOfferDetails?.firstOrNull()?.pricingPhases?.pricingPhaseList?.firstOrNull()?.formattedPrice?.let { "$it pro Jahr" } ?: FALLBACK_SUB
    fun oncePrice(): String = onceDetails?.oneTimePurchaseOfferDetails?.formattedPrice?.let { "$it einmalig" } ?: FALLBACK_ONCE
    fun ready(): Boolean = subDetails != null || onceDetails != null

    private fun save(ctx: Context, pro: Boolean) {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val was = p.getBoolean("pro", false)
        p.edit().putBoolean("pro", pro).apply()
        if (was != pro) onChange?.invoke()
    }

    private fun handle(ctx: Context, purchases: List<Purchase>) {
        var pro = false
        for (p in purchases) {
            if (p.purchaseState == Purchase.PurchaseState.PURCHASED) {
                pro = true
                if (!p.isAcknowledged) client?.acknowledgePurchase(AcknowledgePurchaseParams.newBuilder().setPurchaseToken(p.purchaseToken).build()) { }
            }
        }
        if (pro) save(ctx, true)
    }

    /** Verbindung zu Google Play aufbauen, Produkte und bestehende Käufe abfragen. */
    fun connect(ctx: Context) {
        if (!fromPlay(ctx)) return
        val app = ctx.applicationContext
        val c = client ?: BillingClient.newBuilder(app)
            .setListener(PurchasesUpdatedListener { r, list -> if (r.responseCode == BillingClient.BillingResponseCode.OK && list != null) handle(app, list) })
            .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
            .build().also { client = it }
        if (c.isReady) { refresh(app); return }
        c.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(r: BillingResult) { if (r.responseCode == BillingClient.BillingResponseCode.OK) refresh(app) }
            override fun onBillingServiceDisconnected() {}
        })
    }

    private fun refresh(ctx: Context) {
        val c = client ?: return
        // Produktpreise
        fun query(id: String, type: String, set: (ProductDetails) -> Unit) {
            c.queryProductDetailsAsync(QueryProductDetailsParams.newBuilder().setProductList(listOf(
                QueryProductDetailsParams.Product.newBuilder().setProductId(id).setProductType(type).build())).build()) { r, res ->
                if (r.responseCode == BillingClient.BillingResponseCode.OK) res.productDetailsList.firstOrNull()?.let(set)
            }
        }
        query(SUB_ID, BillingClient.ProductType.SUBS) { subDetails = it }
        query(ONCE_ID, BillingClient.ProductType.INAPP) { onceDetails = it }
        // bestehende Käufe: nur bei erfolgreicher Abfrage das Ergebnis übernehmen
        var subOk = false; var onceOk = false; val found = ArrayList<Purchase>()
        fun done() {
            if (!(subOk && onceOk)) return
            val any = found.any { it.purchaseState == Purchase.PurchaseState.PURCHASED }
            handle(ctx, found); if (!any) save(ctx, false)
        }
        c.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.SUBS).build()) { r, l ->
            if (r.responseCode == BillingClient.BillingResponseCode.OK) { found.addAll(l); subOk = true; done() }
        }
        c.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build()) { r, l ->
            if (r.responseCode == BillingClient.BillingResponseCode.OK) { found.addAll(l); onceOk = true; done() }
        }
    }

    fun restore(ctx: Context) { client?.let { if (it.isReady) refresh(ctx.applicationContext) else connect(ctx) } ?: connect(ctx) }

    /** Kauf starten. Gibt false zurück, wenn Google Play nicht bereit ist. */
    fun buy(activity: Activity, subscription: Boolean): Boolean {
        val c = client ?: return false
        val d = (if (subscription) subDetails else onceDetails) ?: return false
        val pb = BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(d)
        if (subscription) pb.setOfferToken(d.subscriptionOfferDetails?.firstOrNull()?.offerToken ?: return false)
        c.launchBillingFlow(activity, BillingFlowParams.newBuilder().setProductDetailsParamsList(listOf(pb.build())).build())
        return true
    }
}

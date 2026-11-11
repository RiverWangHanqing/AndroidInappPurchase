package org.justalk.inapppurchase.amazon

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.annotation.MainThread
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import com.amazon.device.iap.PurchasingListener
import com.amazon.device.iap.PurchasingService
import com.amazon.device.iap.model.FulfillmentResult
import com.amazon.device.iap.model.ProductDataResponse
import com.amazon.device.iap.model.PurchaseResponse
import com.amazon.device.iap.model.PurchaseUpdatesResponse
import com.amazon.device.iap.model.RequestId
import com.amazon.device.iap.model.UserDataResponse
import org.justalk.inapppurchase.IAPConfig
import org.justalk.inapppurchase.IAPLifecycleObserverRegistry
import org.justalk.inapppurchase.IAPLog
import org.justalk.inapppurchase.IAPManager
import org.justalk.inapppurchase.IAPProductInfo
import org.justalk.inapppurchase.IAPProductType
import org.justalk.inapppurchase.IAPPurchaseInfo
import org.justalk.inapppurchase.IAPResult
import org.justalk.inapppurchase.IAPResultCode
import org.justalk.inapppurchase.IAPPlatform
import org.justalk.inapppurchase.IAPUnfetchedProductCode
import java.text.NumberFormat

// https://developer.amazon.com/zh/docs/in-app-purchasing/iap-overview.html
class IAPManagerAmazon(context: Context) : IAPManager(), PurchasingListener {

    private val queryProductListenerMap = mutableMapOf<RequestId, (IAPResult, Map<String, IAPProductInfo>?) -> Unit>()
    private val queryPurchaseListenerMap = mutableMapOf<RequestId, (IAPResult, Map<String, IAPPurchaseInfo>?) -> Unit>()
    private val purchaseListenerMap = mutableMapOf<RequestId, (IAPResult, IAPPurchaseInfo?) -> Unit>()
    private val userDataListenerMap = mutableMapOf<RequestId, (IAPResult, String?) -> Unit>()
    private val purchaseAutoUpdateListenerList = mutableListOf<(IAPPurchaseInfo) -> Unit>()

    private val queryProductImplListenerMap = mutableMapOf<RequestId, (ProductDataResponse) -> Unit>()
    private val queryPurchaseImplListenerMap = mutableMapOf<RequestId, (PurchaseUpdatesResponse) -> Unit>()
    private val purchaseImplListenerMap = mutableMapOf<RequestId, (PurchaseResponse) -> Unit>()
    private val userDataImplListenerMap = mutableMapOf<RequestId, (UserDataResponse) -> Unit>()
    private val lifecycleObservers = IAPLifecycleObserverRegistry<RequestId>()
    private val currencyFormat by lazy {
        NumberFormat.getCurrencyInstance()
    }
    private val mainHandler by lazy {
        Handler(Looper.getMainLooper())
    }
    private var iapLog: IAPLog? = null

    init {
        PurchasingService.registerListener(context, this)
    }

    override fun queryProduct(
        productType: IAPProductType,
        productIdList: List<String>,
        lifecycleOwner: LifecycleOwner,
        listener: (IAPResult, Map<String, IAPProductInfo>?) -> Unit
    ) {
        if (lifecycleOwner.lifecycle.currentState == Lifecycle.State.DESTROYED) return
        val requestId = PurchasingService.getProductData(productIdList.toSet())
        queryProductListenerMap[requestId] = listener
        lifecycleObservers.add(requestId, lifecycleOwner) {
            queryProductListenerMap[requestId]?.also {
                printLog { "queryProduct end:$requestId, lifecycleOwner DESTROYED" }
                queryProductListenerMap.remove(requestId)
            }
        }

        printLog { "queryProduct start, requestId:$requestId, productType:$productType, productIdList(${productIdList.size}):${productIdList.toTypedArray().contentToString()}" }
        queryProductImplListenerMap[requestId] = listener@{ response ->
            lifecycleObservers.remove(requestId)
            val listenerCache = queryProductListenerMap[requestId]
            queryProductListenerMap.remove(requestId)
            printLog { "queryProduct end, requestId:$requestId, listenerCache:${listenerCache != null}, response:$response" }
            if (listenerCache == null) {
                return@listener
            }
            if (response.requestStatus != ProductDataResponse.RequestStatus.SUCCESSFUL) {
                listenerCache(IAPResult(IAPResultCode.Unknown), null)
                return@listener
            }
            val productInfoMap = mutableMapOf<String, IAPProductInfo>()
            productIdList.forEach { productId ->
                val isUnavailable = productId in response.unavailableSkus
                val product = if (isUnavailable) null else response.productData[productId]
                productInfoMap[productId] = product?.toProductInfo(currencyFormat)
                    ?: IAPProductInfo(productType, productId, "").also {
                        it.unfetchedCode = if (isUnavailable) {
                            IAPUnfetchedProductCode.ProductUnavailable
                        } else {
                            IAPUnfetchedProductCode.Unknown
                        }
                    }
            }
            val resultCode = if (productInfoMap.values.any { it.isUnfetchedProduct }) {
                IAPResultCode.PartialSuccess
            } else {
                IAPResultCode.Ok
            }
            listenerCache(IAPResult(resultCode), productInfoMap)
        }
    }

    override fun queryPurchase(
        productType: IAPProductType?,
        lifecycleOwner: LifecycleOwner,
        listener: (IAPResult, Map<String, IAPPurchaseInfo>?) -> Unit
    ) {
        queryPurchaseImpl(false, productType, lifecycleOwner, listener)
    }

    override fun queryPurchaseHistory(
        productType: IAPProductType?,
        lifecycleOwner: LifecycleOwner,
        listener: (IAPResult, Map<String, IAPPurchaseInfo>?) -> Unit
    ) {
        queryPurchaseImpl(true, productType, lifecycleOwner, listener)
    }

    private fun queryPurchaseImpl(
        queryHistory: Boolean,
        productType: IAPProductType?,
        lifecycleOwner: LifecycleOwner,
        listener: (IAPResult, Map<String, IAPPurchaseInfo>?) -> Unit
    ) {
        if (lifecycleOwner.lifecycle.currentState == Lifecycle.State.DESTROYED) return
        val funcName = if (queryHistory) "queryPurchaseHistory" else "queryPurchase"
        val requestId = PurchasingService.getPurchaseUpdates(queryHistory)
        queryPurchaseListenerMap[requestId] = listener
        lifecycleObservers.add(requestId, lifecycleOwner) {
            queryPurchaseListenerMap[requestId]?.also {
                printLog { "$funcName end:$requestId, lifecycleOwner DESTROYED" }
                queryPurchaseListenerMap.remove(requestId)
            }
        }

        printLog { "$funcName start, requestId:$requestId, productType:$productType" }
        queryPurchaseImplListenerMap[requestId] = listener@{ response ->
            lifecycleObservers.remove(requestId)
            val listenerCache = queryPurchaseListenerMap[requestId]
            queryPurchaseListenerMap.remove(requestId)
            printLog { "$funcName end, requestId:$requestId, listenerCache:${listenerCache != null}, response:$response" }
            if (listenerCache == null) {
                return@listener
            }
            if (response.requestStatus != PurchaseUpdatesResponse.RequestStatus.SUCCESSFUL) {
                listenerCache(IAPResult(IAPResultCode.Unknown), null)
                return@listener
            }
            val productInfoMap = mutableMapOf<String, IAPPurchaseInfo>()
            response.receipts.forEach { receipt ->
                if (productType == null || receipt.productType.toProductType() == productType) {
                    productInfoMap[receipt.sku] = receipt.toPurchaseInfo(response.userData)
                }
            }
            listenerCache(IAPResult(IAPResultCode.Ok), productInfoMap.ifEmpty { null })
        }
    }

    override fun launchPurchase(
        activity: Activity,
        productId: String,
        extraParamsMap: Map<String, Any>?,
        lifecycleOwner: LifecycleOwner,
        listener: (IAPResult, IAPPurchaseInfo?) -> Unit
    ) {
        if (lifecycleOwner.lifecycle.currentState == Lifecycle.State.DESTROYED) return
        val requestId = PurchasingService.purchase(productId)
        purchaseListenerMap[requestId] = listener
        lifecycleObservers.add(requestId, lifecycleOwner) {
            purchaseListenerMap[requestId]?.also {
                printLog { "launchPurchase end:$requestId, lifecycleOwner DESTROYED" }
                purchaseListenerMap.remove(requestId)
            }
        }

        printLog { "launchPurchase start, requestId:$requestId, productId:$productId, extraParamsMap(${extraParamsMap?.size ?: -1}):$extraParamsMap" }
        purchaseImplListenerMap[requestId] = listener@{ response ->
            lifecycleObservers.remove(requestId)
            val listenerCache = purchaseListenerMap[requestId]
            purchaseListenerMap.remove(requestId)
            printLog { "launchPurchase end, requestId:$requestId, listenerCache:${listenerCache != null}, response:$response" }
            if (listenerCache == null) {
                return@listener
            }
            if (response.requestStatus != PurchaseResponse.RequestStatus.SUCCESSFUL) {
                listenerCache(IAPResult(response.requestStatus.toResultCode()), null)
                return@listener
            }
            listenerCache(IAPResult(IAPResultCode.Ok), response.toPurchaseInfo())
        }
    }

    override fun acknowledge(
        purchaseInfo: IAPPurchaseInfo,
        lifecycleOwner: LifecycleOwner,
        listener: (IAPResult, Boolean) -> Unit
    ) {
        if (lifecycleOwner.lifecycle.currentState == Lifecycle.State.DESTROYED) return
        PurchasingService.notifyFulfillment(purchaseInfo.orderId, FulfillmentResult.FULFILLED)
        listener(IAPResult(IAPResultCode.Ok), true)
    }

    override fun consume(
        purchaseInfo: IAPPurchaseInfo,
        lifecycleOwner: LifecycleOwner,
        listener: (IAPResult, Boolean) -> Unit
    ) {
        if (lifecycleOwner.lifecycle.currentState == Lifecycle.State.DESTROYED) return
        PurchasingService.notifyFulfillment(purchaseInfo.orderId, FulfillmentResult.FULFILLED)
        listener(IAPResult(IAPResultCode.Ok), true)
    }

    override fun addPurchaseAutoUpdateListener(listener: (IAPPurchaseInfo) -> Unit) {
        purchaseAutoUpdateListenerList.add(listener)
    }

    override fun removePurchaseAutoUpdateListener(listener: (IAPPurchaseInfo) -> Unit) {
        purchaseAutoUpdateListenerList.remove(listener)
    }

    override fun destroy() {
        lifecycleObservers.clear()
        // 清理Handler和所有回调
        mainHandler.removeCallbacksAndMessages(null)
        
        // 清理所有监听器Map
        queryProductListenerMap.clear()
        queryPurchaseListenerMap.clear()
        purchaseListenerMap.clear()
        userDataListenerMap.clear()
        purchaseAutoUpdateListenerList.clear()
        
        // 清理Amazon特定的监听器Map
        queryProductImplListenerMap.clear()
        queryPurchaseImplListenerMap.clear()
        purchaseImplListenerMap.clear()
        userDataImplListenerMap.clear()
    }

    override fun platform() = IAPPlatform.Amazon

    override fun getAmazonUserId(lifecycleOwner: LifecycleOwner, listener: (IAPResult, String?) -> Unit) {
        if (lifecycleOwner.lifecycle.currentState == Lifecycle.State.DESTROYED) return
        val requestId = PurchasingService.getUserData()
        userDataListenerMap[requestId] = listener
        lifecycleObservers.add(requestId, lifecycleOwner) {
            userDataListenerMap[requestId]?.also {
                printLog { "getAmazonUserId end:$requestId, lifecycleOwner DESTROYED" }
                userDataListenerMap.remove(requestId)
            }
        }

        printLog { "getAmazonUserId start, requestId:$requestId" }
        userDataImplListenerMap[requestId] = listener@{ response ->
            lifecycleObservers.remove(requestId)
            val listenerCache = userDataListenerMap[requestId]
            userDataListenerMap.remove(requestId)
            printLog { "getAmazonUserId end, requestId:$requestId, listenerCache:${listenerCache != null}, response:$response" }
            if (listenerCache == null) {
                return@listener
            }
            if (response.requestStatus != UserDataResponse.RequestStatus.SUCCESSFUL) {
                listenerCache(IAPResult(IAPResultCode.Unknown), null)
                return@listener
            }
            listenerCache(IAPResult(IAPResultCode.Ok), response.userData.userId.takeIf { !it.isNullOrEmpty() })
        }
    }

    @MainThread
    override fun queryStoreCountryCode(lifecycleOwner: LifecycleOwner, listener: (IAPResult, countryCode: String?) -> Unit) {
        if (lifecycleOwner.lifecycle.currentState == Lifecycle.State.DESTROYED) return
        listener(IAPResult(IAPResultCode.FeatureNotSupport), null)
    }

    /** Amazon 不支持订阅应用内提醒，通过 listener 返回不支持，不发起请求。 */
    @MainThread
    override fun showInAppMessages(activity: Activity, listener: (IAPResult, purchaseToken: String?) -> Unit) {
        listener(IAPResult(IAPResultCode.FeatureNotSupport), null)
    }

    override fun onUserDataResponse(userDataResponse: UserDataResponse) {
        printLog { "onUserDataResponse:$userDataResponse" }
        mainHandler.post {
            userDataImplListenerMap[userDataResponse.requestId]?.also { listener ->
                listener(userDataResponse)
                userDataImplListenerMap.remove(userDataResponse.requestId)
            }
        }
    }

    override fun onProductDataResponse(productDataResponse: ProductDataResponse) {
        printLog { "onProductDataResponse:$productDataResponse" }
        mainHandler.post {
            queryProductImplListenerMap[productDataResponse.requestId]?.also { listener ->
                listener(productDataResponse)
                queryProductImplListenerMap.remove(productDataResponse.requestId)
            }
        }
    }

    override fun onPurchaseResponse(purchaseResponse: PurchaseResponse) {
        printLog { "onPurchaseResponse:$purchaseResponse" }
        mainHandler.post {
            purchaseImplListenerMap[purchaseResponse.requestId]?.also { listener ->
                listener(purchaseResponse)
                purchaseImplListenerMap.remove(purchaseResponse.requestId)
            } ?: run {
                val purchaseInfo = purchaseResponse.toPurchaseInfo()
                purchaseAutoUpdateListenerList.forEach { listener ->
                    listener(purchaseInfo)
                }
            }
        }
    }

    override fun onPurchaseUpdatesResponse(purchaseUpdatesResponse: PurchaseUpdatesResponse) {
        printLog { "onPurchaseUpdatesResponse:$purchaseUpdatesResponse" }
        mainHandler.post {
            queryPurchaseImplListenerMap[purchaseUpdatesResponse.requestId]?.also { listener ->
                listener(purchaseUpdatesResponse)
                queryPurchaseImplListenerMap.remove(purchaseUpdatesResponse.requestId)
            }
        }
    }

    private fun printLog(msg: () -> String) {
        if (IAPConfig.debugLogEnable) {
            (iapLog ?: IAPConfig.getLogInstance().also { iapLog = it }).d("IAPManagerAmazon", msg())
        }
    }

}
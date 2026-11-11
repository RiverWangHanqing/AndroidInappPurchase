package org.justalk.inapppurchase

import android.app.Activity
import android.content.Context
import androidx.annotation.MainThread
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import org.justalk.inapppurchase.amazon.IAPManagerAmazon
import org.justalk.inapppurchase.googleplay.IAPManagerGooglePlay

/**
 * 内购操作通过 [IAPResult] 返回调用状态及平台提供的诊断信息。
 * 带 lifecycleOwner 的接口在其生命周期已为 DESTROYED 时直接返回，不发起平台操作，也不回调 listener。
 */
abstract class IAPManager {

    /**
     * 查询商品详情
     * 订阅商品和消耗商品的查询需要分开调用
     * @param listener 查询结果不全或包含未获取商品时返回 PartialSuccess 和已有结果，全部为未获取商品时也返回 PartialSuccess；
     * 未获取原因见 IAPProductInfo.unfetchedCode；
     * 平台查询失败时 Map 为 null
     */
    abstract fun queryProduct(productType: IAPProductType, productIdList: List<String>, lifecycleOwner: LifecycleOwner = ProcessLifecycleOwner.get(), listener: (IAPResult, Map<String, IAPProductInfo>?) -> Unit)

    /**
     * 查询已购买的商品订单
     * @param productType 传 null 时同时查询订阅商品订单和消耗商品订单
     * Google Play 合并查询时任一成功即返回 Ok，并采用成功一侧的诊断信息；两次均失败则返回 Unknown，采用订阅查询的诊断信息
     * @param listener 没有查询到订单时返回的 Map 为 null
     */
    abstract fun queryPurchase(productType: IAPProductType? = null, lifecycleOwner: LifecycleOwner = ProcessLifecycleOwner.get(), listener: (IAPResult, Map<String, IAPPurchaseInfo>?) -> Unit)

    /**
     * 查询曾经购买过的历史商品订单
     * Google Play Billing Library 8 已经移除历史订单查询接口，改为返回当前生效的订单
     * @param productType 传 null 时同时查询订阅商品订单和消耗商品订单
     * @param listener 没有查询到订单时返回的 Map 为 null
     */
    abstract fun queryPurchaseHistory(productType: IAPProductType? = null, lifecycleOwner: LifecycleOwner = ProcessLifecycleOwner.get(), listener: (IAPResult, Map<String, IAPPurchaseInfo>?) -> Unit)

    /**
     * 发起内购商品的购买操作
     */
    abstract fun launchPurchase(activity: Activity, productId: String, extraParamsMap: Map<String, Any>? = null, lifecycleOwner: LifecycleOwner = ProcessLifecycleOwner.get(), listener: (IAPResult, IAPPurchaseInfo?) -> Unit)

    /**
     * 订阅型商品的订单确认操作
     */
    abstract fun acknowledge(purchaseInfo: IAPPurchaseInfo, lifecycleOwner: LifecycleOwner = ProcessLifecycleOwner.get(), listener: (IAPResult, Boolean) -> Unit)

    /**
     * 消耗型商品的订单消耗操作
     */
    abstract fun consume(purchaseInfo: IAPPurchaseInfo, lifecycleOwner: LifecycleOwner = ProcessLifecycleOwner.get(), listener: (IAPResult, Boolean) -> Unit)

    /**
     * 不是通过 [launchPurchase] 生成的订单，可以通过这个回调来接收
     */
    abstract fun addPurchaseAutoUpdateListener(listener: (IAPPurchaseInfo) -> Unit)

    /**
     * 移除用于接收非 [launchPurchase] 生成的订单的回调
     */
    abstract fun removePurchaseAutoUpdateListener(listener: (IAPPurchaseInfo) -> Unit)

    /**
     * 释放资源
     */
    abstract fun destroy()

    /**
     * 内购平台
     */
    abstract fun platform(): IAPPlatform

    /**
     * 获取支付平台的 userId
     * 仅亚马逊平台有
     */
    abstract fun getAmazonUserId(lifecycleOwner: LifecycleOwner = ProcessLifecycleOwner.get(), listener: (IAPResult, String?) -> Unit)

    /**
     * 查询用户的付款国家，返回 ISO 3166-1 alpha-2 国家码；Google Play 支持，Amazon 暂不支持，返回 FeatureNotSupport。
     * 主线程调用并回调；lifecycleOwner 已销毁时不发起查询，销毁或 manager 释放时清理未完成查询的回调。
     * 国家码仅供本次使用，不得缓存或持久化，也不得用于用户画像、广告或营销跟踪。
     * 地区规则由接入方判断，国家码本身不代表商品一定可购买。
     * @param listener 查询失败时国家码为 null；Google 返回成功但没有国家码时返回 Unknown，保留诊断信息。
     */
    @MainThread
    abstract fun queryStoreCountryCode(lifecycleOwner: LifecycleOwner = ProcessLifecycleOwner.get(), listener: (IAPResult, countryCode: String?) -> Unit)

    /**
     * 请求订阅事务提醒；当前仅 Google Play 支持，其他平台通过 listener 回调不支持。
     * 主线程调用，宿主 Activity 必须已恢复且窗口已附着；频率由调用方控制，连接由平台实现处理。
     * 调用失败或 Google 提醒处理结果均通过主线程的 listener 返回，不自动绑定页面生命周期，应避免捕获 Activity。
     * listener 通过 IAPResult.resultCode 返回结果，purchaseToken 用于验单。
     * Google 订阅状态更新回调 SubscriptionStatusUpdated，其余提醒状态回调 Unknown，由调用方决定是否处理。
     * 提醒处理码与购买结果码含义不同，不使用购买结果映射。
     */
    @MainThread
    abstract fun showInAppMessages(activity: Activity, listener: (IAPResult, purchaseToken: String?) -> Unit)

    companion object {

        /** 与订单绑定的账号信息，[launchPurchase] 接口的 extraParamsMap 的 key，value 类型为 [String] */
        const val PURCHASE_ARG_ACCOUNT_ID = "accountId"
        /** GooglePlay 应用商店的包名 */
        const val PKG_GOOGLE_PLAY_STORE: String = "com.android.vending"
        /** Amazon 应用商店的包名  */
        const val PKG_AMAZON_STORE: String = "com.amazon.venezia"

        /**
         * 自动选择合适的内购平台
         */
        fun preferredIAPManager(context: Context): IAPManager? {
            if (isAppInstalledFrom(context, PKG_AMAZON_STORE)) {
                return IAPManagerAmazon(context)
            }
            if (isPackageInstalled(context, PKG_GOOGLE_PLAY_STORE)) {
                return IAPManagerGooglePlay(context)
            }
            return null
        }

        fun isPackageInstalled(context: Context, packageName: String): Boolean {
            return try {
                context.packageManager.getPackageInfo(packageName, 0)
                true
            } catch (_: Throwable) {
                false
            }
        }

        fun isAppInstalledFrom(context: Context, installer: String): Boolean {
            return try {
                context.packageManager.getInstallerPackageName(context.packageName)?.contains(installer) == true
            } catch (_: Throwable) {
                false
            }
        }

    }

}
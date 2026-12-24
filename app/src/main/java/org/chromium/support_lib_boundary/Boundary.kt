// The names and signatures WebView's own support glue looks for. androidx.webkit ships the same
// interfaces; Rota declares only the few it uses instead of adding the library.
package org.chromium.support_lib_boundary

import android.net.Uri
import android.webkit.WebView
import java.lang.reflect.InvocationHandler

interface WebViewProviderFactoryBoundaryInterface {
    fun createWebView(webView: WebView): InvocationHandler
    fun getSupportedFeatures(): Array<String>
    fun getProxyController(): InvocationHandler
}

interface ProxyControllerBoundaryInterface {
    fun setProxyOverride(proxyRules: Array<Array<String>>, bypassRules: Array<String>, listener: Runnable, executor: java.util.concurrent.Executor)
    fun setProxyOverride(proxyRules: Array<Array<String>>, bypassRules: Array<String>, listener: Runnable, executor: java.util.concurrent.Executor, reverseBypass: Boolean)
    fun clearProxyOverride(listener: Runnable, executor: java.util.concurrent.Executor)
}

interface WebViewProviderBoundaryInterface {
    fun addDocumentStartJavaScript(script: String, allowedOriginRules: Array<String>): InvocationHandler
    fun addWebMessageListener(jsObjectName: String, allowedOriginRules: Array<String>, listener: InvocationHandler)
}

interface ScriptHandlerBoundaryInterface {
    fun remove()
}

interface WebMessageBoundaryInterface {
    fun getData(): String?
}

interface JsReplyProxyBoundaryInterface {
    fun postMessage(message: String)
}

interface WebMessageListenerBoundaryInterface {
    fun onPostMessage(view: WebView, message: InvocationHandler, sourceOrigin: Uri, isMainFrame: Boolean, replyProxy: InvocationHandler)
    fun getSupportedFeatures(): Array<String>
}

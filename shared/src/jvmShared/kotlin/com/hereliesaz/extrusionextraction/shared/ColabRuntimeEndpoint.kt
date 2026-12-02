package com.hereliesaz.extrusionextraction.shared

import java.net.URI
import java.net.URISyntaxException

/** The only host family the runtime proxy URL returned by the Colab API may point at: the Colab web origin
 * (`colab.research.google.com`) and its subdomains. The proxy token goes to whatever host this accepts.
 *
 * UNVERIFIED against a live runtime: this is the narrowest pattern the code and docs support (the notebook
 * and Custom Tab surfaces use this origin, and Colab tunnels runtime traffic under it), not a documented
 * contract of the Colab API's `connectionInfo.url`. It deliberately excludes the wide `googleapis.com` and
 * `googleusercontent.com` families, which include hosts that serve other people's content. If a real runtime
 * reports a different proxy host, add exactly that host here after confirming it; do not widen to a suffix.
 */
internal const val COLAB_RUNTIME_HOST="colab.research.google.com"

/** Whether [host] is [COLAB_RUNTIME_HOST] or a proper subdomain of it (case-insensitive). */
internal fun isColabRuntimeHost(host:String):Boolean {
    val h=host.lowercase()
    return h==COLAB_RUNTIME_HOST || h.endsWith(".$COLAB_RUNTIME_HOST")
}

/** Validate the runtime proxy URL from `connectionInfo` and return it without a trailing slash.
 * Requires https, the default port, no userinfo, query or fragment, and an allowed host. Redirects are
 * never followed by the transfer, so a validated URL is also where the token is sent.
 */
internal fun validatedColabRuntimeUrl(url:String):String {
    val trimmed=url.trimEnd('/')
    val uri=try { URI(trimmed) } catch(e:URISyntaxException) { throw IllegalArgumentException("Invalid Colab runtime URL.",e) }
    val host=uri.host ?: throw IllegalArgumentException("Invalid Colab runtime URL.")
    require(uri.scheme=="https" && uri.userInfo==null && uri.query==null && uri.fragment==null &&
        (uri.port==-1 || uri.port==443) && isColabRuntimeHost(host)) { "Unexpected Colab runtime endpoint." }
    return trimmed
}

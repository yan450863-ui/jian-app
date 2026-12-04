package cn.jianapp.downloader.core;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import okhttp3.Call;
import okhttp3.CookieJar;
import okhttp3.OkHttpClient;
import okhttp3.Request;

/**
 * Explicit HTTP transport shared by the download engine and HLS support.
 *
 * <p>OkHttp is configured without a cookie jar or authenticator, and automatic
 * redirects are disabled. This class follows redirects itself so approved request
 * headers can be permanently stripped once a chain leaves the original origin.</p>
 */
public final class HttpTransport {
    private static final int MAX_REDIRECTS = 8;
    private static final java.util.regex.Pattern HEADER_NAME =
            java.util.regex.Pattern.compile("^[!#$%&'*+.^_`|~0-9A-Za-z-]+$");
    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .cookieJar(CookieJar.NO_COOKIES)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build();
    private static final OkHttpClient PUBLIC_CLIENT = CLIENT.newBuilder()
            .connectionPool(new okhttp3.ConnectionPool())
            .dns(host -> PublicAttachmentNetwork.checkedAnswers(okhttp3.Dns.SYSTEM.lookup(host)))
            .proxy(java.net.Proxy.NO_PROXY)
            .authenticator(okhttp3.Authenticator.NONE)
            .proxyAuthenticator(okhttp3.Authenticator.NONE)
            .protocols(Collections.singletonList(okhttp3.Protocol.HTTP_1_1))
            .build();

    private HttpTransport() {}

    public static Response open(
            URI credentialOrigin,
            URI target,
            Map<String, String> authorizedHeaders,
            String range,
            String ifRange,
            DownloadEngine.Control control) throws IOException {
        if (target == null) {
            throw new DownloadException(DownloadException.Code.INVALID_SOURCE, "missing URI");
        }
        if (control == null) {
            control = new DownloadEngine.Control();
        }
        validateHttpUri(target);
        boolean publicOnly = control.publicOnly;
        if (publicOnly) PublicAttachmentNetwork.validate(target);
        if (credentialOrigin != null) {
            validateHttpUri(credentialOrigin);
        }
        validateHeaderValue(range);
        validateHeaderValue(ifRange);
        Map<String, String> safeHeaders = copyAndValidateHeaders(authorizedHeaders);
        if (publicOnly && !safeHeaders.isEmpty()) {
            throw new DownloadException(DownloadException.Code.INVALID_HEADER, "public attachment credentials rejected");
        }
        URI current = withoutFragment(target);
        String previousScheme = null;
        boolean credentialsAllowed = credentialOrigin != null;

        for (int redirects = 0; redirects <= MAX_REDIRECTS; redirects++) {
            control.check();
            validateHttpUri(current);
            String scheme = lower(current.getScheme());
            validateRedirectScheme(previousScheme, current);

            boolean sameApprovedOrigin =
                    credentialOrigin != null && sameOrigin(credentialOrigin, current);
            if (!sameApprovedOrigin) {
                // Sticky: returning to the original origin later must not restore secrets.
                credentialsAllowed = false;
            }

            Request.Builder request = new Request.Builder()
                    .url(current.toASCIIString())
                    .header("Accept-Encoding", "identity");
            if (credentialsAllowed && sameApprovedOrigin) {
                for (Map.Entry<String, String> entry : safeHeaders.entrySet()) {
                    request.header(entry.getKey(), entry.getValue());
                }
            }
            if (range != null && !range.isEmpty()) {
                request.header("Range", range);
            }
            if (ifRange != null && !ifRange.isEmpty()) {
                request.header("If-Range", ifRange);
            }

            Call call = (publicOnly ? PUBLIC_CLIENT : CLIENT).newCall(request.build());
            Closeable registration = call::cancel;
            control.addCloseable(registration);
            boolean transferred = false;
            okhttp3.Response network = null;
            try {
                network = call.execute();
                control.check();
                String location = network.header("Location");
                int status = network.code();
                if (isRedirect(status) && location != null && !location.isEmpty()) {
                    if (redirects == MAX_REDIRECTS) {
                        throw new DownloadException(
                                DownloadException.Code.TOO_MANY_REDIRECTS,
                                "redirect limit reached");
                    }
                    URI next;
                    try {
                        URI resolved = current.resolve(new URI(location));
                        if (publicOnly) PublicAttachmentNetwork.validate(resolved);
                        next = withoutFragment(resolved);
                    } catch (IllegalArgumentException | URISyntaxException e) {
                        throw new DownloadException(
                                DownloadException.Code.MALFORMED_RESPONSE,
                                "invalid redirect location");
                    }
                    validateRedirectScheme(scheme, next);
                    validateHttpUri(next);
                    previousScheme = scheme;
                    current = next;
                    network.close();
                    continue;
                }

                Map<String, String> responseHeaders = captureHeaders(network);
                URI finalUri = network.request().url().uri();
                Response response = new Response(
                        control, registration, network, finalUri, status,
                        responseHeaders, network.body().byteStream());
                transferred = true;
                return response;
            } catch (IOException e) {
                if (e instanceof DownloadException || e instanceof java.io.InterruptedIOException) {
                    throw e;
                }
                try {
                    control.check();
                } catch (java.io.InterruptedIOException stopped) {
                    throw stopped;
                }
                throw new DownloadException(DownloadException.Code.NETWORK, "HTTP request failed", e);
            } finally {
                if (!transferred) {
                    if (network != null) {
                        network.close();
                    }
                    control.removeCloseable(registration);
                    call.cancel();
                }
            }
        }
        throw new DownloadException(
                DownloadException.Code.TOO_MANY_REDIRECTS, "redirect limit reached");
    }

    static boolean sameOrigin(URI first, URI second) {
        if (first == null || second == null) {
            return false;
        }
        return lower(first.getScheme()).equals(lower(second.getScheme()))
                && lower(first.getHost()).equals(lower(second.getHost()))
                && effectivePort(first) == effectivePort(second);
    }

    public static void validateHttpUri(URI uri) throws DownloadException {
        if (uri == null || uri.getScheme() == null || uri.getHost() == null) {
            throw new DownloadException(
                    DownloadException.Code.INVALID_SOURCE, "absolute HTTP URI required");
        }
        String scheme = lower(uri.getScheme());
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new DownloadException(
                    DownloadException.Code.INVALID_SOURCE, "HTTP or HTTPS required");
        }
        if (uri.getUserInfo() != null) {
            throw new DownloadException(
                    DownloadException.Code.INVALID_SOURCE, "URI user info is not accepted");
        }
    }

    static void validateRedirectScheme(String previousScheme, URI next)
            throws DownloadException {
        if ("https".equals(lower(previousScheme))
                && "http".equals(lower(next.getScheme()))) {
            throw new DownloadException(
                    DownloadException.Code.INSECURE_REDIRECT, "HTTPS downgrade blocked");
        }
    }

    private static Map<String, String> copyAndValidateHeaders(Map<String, String> source)
            throws DownloadException {
        TreeMap<String, String> result = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        if (source == null) {
            return Collections.unmodifiableMap(result);
        }
        for (Map.Entry<String, String> entry : source.entrySet()) {
            String name = entry.getKey();
            String value = entry.getValue();
            if (name == null || value == null || !HEADER_NAME.matcher(name).matches()
                    || !validHeaderValue(value)) {
                throw new DownloadException(
                        DownloadException.Code.INVALID_HEADER, "invalid request header");
            }
            String lower = name.toLowerCase(java.util.Locale.ROOT);
            if ("host".equals(lower) || "connection".equals(lower)
                    || "content-length".equals(lower) || "transfer-encoding".equals(lower)
                    || "accept-encoding".equals(lower) || "range".equals(lower)
                    || "if-range".equals(lower)) {
                continue;
            }
            result.put(name, value);
        }
        return Collections.unmodifiableMap(result);
    }

    private static void validateHeaderValue(String value) throws DownloadException {
        if (value != null && !value.isEmpty() && !validHeaderValue(value)) {
            throw new DownloadException(
                    DownloadException.Code.INVALID_HEADER, "invalid request header value");
        }
    }

    private static boolean validHeaderValue(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if ((c < 0x20 && c != '\t') || c == 0x7f) {
                return false;
            }
        }
        return true;
    }

    private static Map<String, String> captureHeaders(okhttp3.Response response) {
        TreeMap<String, String> result = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (Map.Entry<String, java.util.List<String>> entry
                : response.headers().toMultimap().entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null && !entry.getValue().isEmpty()) {
                result.put(entry.getKey(), entry.getValue().get(0));
            }
        }
        return Collections.unmodifiableMap(result);
    }

    static URI withoutFragment(URI uri) throws DownloadException {
        try {
            String text = uri.toString();
            int fragment = text.indexOf('#');
            return URI.create(fragment < 0 ? text : text.substring(0, fragment));
        } catch (IllegalArgumentException e) {
            throw new DownloadException(
                    DownloadException.Code.INVALID_SOURCE, "invalid URI", e);
        }
    }

    private static boolean isRedirect(int status) {
        return status == 301 || status == 302 || status == 303
                || status == 307 || status == 308;
    }

    private static int effectivePort(URI uri) {
        if (uri.getPort() != -1) {
            return uri.getPort();
        }
        return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    private static String lower(String value) {
        return value == null ? "" : value.toLowerCase(java.util.Locale.ROOT);
    }

    public static final class Response implements Closeable {
        private final DownloadEngine.Control control;
        private final Closeable registration;
        private final okhttp3.Response network;
        private final URI uri;
        private final int status;
        private final Map<String, String> headers;
        private final InputStream body;
        private final AtomicBoolean closed = new AtomicBoolean();

        private Response(
                DownloadEngine.Control control,
                Closeable registration,
                okhttp3.Response network,
                URI uri,
                int status,
                Map<String, String> headers,
                InputStream body) {
            this.control = control;
            this.registration = registration;
            this.network = network;
            this.uri = uri;
            this.status = status;
            this.headers = headers;
            this.body = body;
        }

        public int status() {
            return status;
        }

        public String header(String name) {
            return name == null ? null : headers.get(name);
        }

        public URI uri() {
            return uri;
        }

        public InputStream body() {
            return body;
        }

        @Override
        public void close() {
            if (closed.compareAndSet(false, true)) {
                network.close();
                control.removeCloseable(registration);
                try {
                    registration.close();
                } catch (IOException ignored) {
                    // Closing a response is best effort.
                }
            }
        }
    }
}

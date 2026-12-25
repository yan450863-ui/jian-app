package cn.jianapp.downloader.core;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Public-only egress policy. The checked DNS answers are also the socket destinations. */
public final class PublicAttachmentNetwork {
    private static final Set<String> LOCAL_SUFFIXES = Set.of(
            "local", "localhost", "internal", "lan", "home", "test", "invalid", "onion", "alt");

    private PublicAttachmentNetwork() {}

    public static void validate(URI uri) throws DownloadException {
        HttpTransport.validateHttpUri(uri);
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        String suffix = host.substring(host.lastIndexOf('.') + 1);
        int defaultPort = "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
        if (uri.toASCIIString().length() > 4096 || uri.getRawQuery() != null || uri.getRawFragment() != null
                || (uri.getPort() != -1 && uri.getPort() != defaultPort)
                || !host.matches("[a-z0-9-]+(?:\\.[a-z0-9-]+)+")
                || Character.isDigit(host.charAt(host.length() - 1)) || LOCAL_SUFFIXES.contains(suffix)) {
            throw new DownloadException(DownloadException.Code.INVALID_SOURCE, "public attachment address rejected");
        }
    }

    public static List<InetAddress> checkedAnswers(List<InetAddress> answers) throws UnknownHostException {
        if (answers.isEmpty() || answers.stream().anyMatch(answer -> !isPublic(answer))) {
            throw new UnknownHostException("Attachment address is not public");
        }
        return answers;
    }

    private static boolean isPublic(InetAddress address) {
        byte[] ip = address.getAddress();
        int a = ip[0] & 255, b = ip[1] & 255, c = ip[2] & 255;
        if (ip.length == 4) {
            return a >= 1 && a <= 223 && a != 10 && a != 127
                    && !(a == 100 && b >= 64 && b <= 127 || a == 169 && b == 254
                    || a == 172 && b >= 16 && b <= 31 || a == 192 && (b == 0 || b == 168 || b == 88 && c == 99)
                    || a == 198 && (b == 18 || b == 19 || b == 51 && c == 100)
                    || a == 203 && b == 0 && c == 113);
        }
        if (ip.length != 16 || a < 0x20 || a > 0x3f) return false;
        // Exclude transition/special allocations, documentation and retired 6bone.
        return !(a == 0x20 && (b == 2 || b == 1 && (c < 2 || c == 0x0d && (ip[3] & 255) == 0xb8))
                || a == 0x3f && (b == 0xfe || (b & 0xf0) == 0xf0));
    }
}

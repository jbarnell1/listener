package org.listener.capture;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

final class Protocol {
    /** An HTTPS app address with an optional path, and nothing else in it. */
    static String origin(String input) {
        return endpoint(input).replaceAll("/ingest$", "");
    }

    static String endpoint(String input) {
        String url = input.trim().replaceAll("/+$", "");
        URI uri = URI.create(url);
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                || uri.getRawUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                || !uri.normalize().equals(uri)) throw new IllegalArgumentException();
        return url.endsWith("/ingest") ? url : url + "/ingest";
    }

    static String migrated(String current, String from, String to) {
        if (from.isEmpty() || to.isEmpty() || !current.equals(endpoint(from))) return current;
        URI before = URI.create(current), after = URI.create(endpoint(to));
        String host = before.getHost();
        if (!host.endsWith(".ts.net") || host.indexOf('.') == host.lastIndexOf('.')
                || !host.substring(host.indexOf('.')).equals(after.getHost().substring(
                        Math.max(0, after.getHost().indexOf('.'))))
                || !before.getPath().equals(after.getPath())) return current;
        return after.toString();
    }

    static String signature(String secret, String timestamp, byte[] wav) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        mac.update(timestamp.getBytes(StandardCharsets.US_ASCII));
        StringBuilder out = new StringBuilder();
        for (byte b : mac.doFinal(wav)) out.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
        return out.toString();
    }
}

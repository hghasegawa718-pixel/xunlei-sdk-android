package com.android.providers.downloads;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashMap;
import java.util.Map;

/** Minimal DownloadHttpHelper used by the xunlei XlManager trial/speedup code. */
public class DownloadHttpHelper {
    public static class Request {
        private String url;
        private byte[] content;
        private final Map<String, String> headers = new HashMap<String, String>();

        public Request post() { return this; }

        public Request url(String u) { this.url = u; return this; }

        public Request contentByte(byte[] b) { this.content = b; return this; }

        public Request header(String k, String v) { headers.put(k, v); return this; }

        public Response exec() throws Exception {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            for (Map.Entry<String, String> e : headers.entrySet()) {
                if ("Accept-Encoding".equalsIgnoreCase(e.getKey())) continue; // avoid gzip
                c.setRequestProperty(e.getKey(), e.getValue());
            }
            if (content != null) {
                c.setFixedLengthStreamingMode(content.length);
                OutputStream os = c.getOutputStream();
                os.write(content);
                os.close();
            }
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            if (in != null) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                in.close();
            }
            c.disconnect();
            return new Response(bo.toByteArray());
        }
    }

    public static class Response {
        private final byte[] data;
        Response(byte[] data) { this.data = data; }
        public Body body() { return new Body(data); }
        public static class Body {
            private final byte[] data;
            Body(byte[] data) { this.data = data; }
            public byte[] bytes() { return data; }
        }
    }
}

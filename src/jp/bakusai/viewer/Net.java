package jp.bakusai.viewer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URL;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/** HTTPS GET. Android 4.4 has TLS 1.2 switched off by default, so it is enabled explicitly there. */
final class Net {
    static final class Resp { int status; String html; }

    interface Fetcher { Resp get(String path); }

    static Fetcher fetcher = new Fetcher() { public Resp get(String path) { return realGet(path); } };
    static int sdk = 99;
    private static SSLSocketFactory tls12;

    static Resp get(String path) { return fetcher.get(path); }

    private static synchronized SSLSocketFactory factory() throws Exception {
        if (tls12 == null) {
            SSLContext ctx = SSLContext.getInstance("TLSv1.2");
            ctx.init(null, null, null);
            final SSLSocketFactory f = ctx.getSocketFactory();
            tls12 = new SSLSocketFactory() {
                private Socket fix(Socket s) {
                    if (s instanceof SSLSocket) ((SSLSocket) s).setEnabledProtocols(new String[] {"TLSv1.2"});
                    return s;
                }
                public String[] getDefaultCipherSuites() { return f.getDefaultCipherSuites(); }
                public String[] getSupportedCipherSuites() { return f.getSupportedCipherSuites(); }
                public Socket createSocket(Socket s, String h, int p, boolean a) throws IOException { return fix(f.createSocket(s, h, p, a)); }
                public Socket createSocket(String h, int p) throws IOException { return fix(f.createSocket(h, p)); }
                public Socket createSocket(String h, int p, InetAddress la, int lp) throws IOException { return fix(f.createSocket(h, p, la, lp)); }
                public Socket createSocket(InetAddress h, int p) throws IOException { return fix(f.createSocket(h, p)); }
                public Socket createSocket(InetAddress h, int p, InetAddress la, int lp) throws IOException { return fix(f.createSocket(h, p, la, lp)); }
            };
        }
        return tls12;
    }

    static Resp realGet(String path) {
        Resp r = new Resp();
        HttpsURLConnection c = null;
        try {
            c = (HttpsURLConnection) new URL("https://bakusai.com" + path).openConnection();
            if (sdk < 22) c.setSSLSocketFactory(factory());
            c.setConnectTimeout(12000);
            c.setReadTimeout(25000);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:120.0) Gecko/20100101 Firefox/120.0");
            c.setRequestProperty("Accept", "text/html,application/xhtml+xml");
            c.setRequestProperty("Accept-Language", "ja,en;q=0.5");
            c.setRequestProperty("Referer", "https://bakusai.com/");
            r.status = c.getResponseCode();
            InputStream in = r.status >= 400 ? c.getErrorStream() : c.getInputStream();
            if (in == null) return r;
            ByteArrayOutputStream bo = new ByteArrayOutputStream(131072);
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
                if (bo.size() > 40 * 1024 * 1024) break;
            }
            in.close();
            r.html = new String(bo.toByteArray(), "UTF-8");
        } catch (Exception e) {
            r.status = 0;
            r.html = null;
        } finally {
            if (c != null) c.disconnect();
        }
        return r;
    }
}

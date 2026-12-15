package com.gdutelc.common.config;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.junit.jupiter.api.Test;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OkhttpConfigurationTlsTest {

    @Test
    void acceptsGdutApexCertificateForCampusSubdomainYjsxt() throws Exception {
        try (TestTlsServer server = startServer("CN=gdut.edu.cn, O=广东工业大学, L=广州, ST=广东, C=CN",
                "dns:gdut.edu.cn,dns:gdut.cn", null)) {
            OkHttpClient client = loopbackClient(new OkhttpConfiguration());
            Request request = new Request.Builder()
                    .url("https://yjsxt.gdut.edu.cn:" + server.port() + "/gsapp/sys/yjsemaphome/portal/index.do")
                    .build();
            try (Response response = client.newCall(request).execute()) {
                assertEquals(200, response.code());
                assertEquals("ok", response.body().string());
            }
        }
    }

    @Test
    void acceptsAnySelfSignedCertificateRegardlessOfSubjectAltNames() throws Exception {
        try (TestTlsServer server = startServer("CN=internal-gateway.local",
                "dns:internal-gateway.local", null)) {
            OkHttpClient client = loopbackClient(new OkhttpConfiguration());
            Request request = new Request.Builder()
                    .url("https://yjsxt.gdut.edu.cn:" + server.port() + "/gsapp/sys/yjsemaphome/portal/index.do")
                    .build();
            try (Response response = client.newCall(request).execute()) {
                assertEquals(200, response.code());
                assertEquals("ok", response.body().string());
            }
        }
    }

    @Test
    void acceptsExpiredShortTermCertificate() throws Exception {
        try (TestTlsServer server = startServer("CN=gdut.edu.cn",
                "dns:gdut.edu.cn", "-10d")) {
            OkHttpClient client = loopbackClient(new OkhttpConfiguration());
            Request request = new Request.Builder()
                    .url("https://yjsxt.gdut.edu.cn:" + server.port() + "/gsapp/sys/yjsemaphome/portal/index.do")
                    .build();
            try (Response response = client.newCall(request).execute()) {
                assertEquals(200, response.code());
                assertEquals("ok", response.body().string());
            }
        }
    }

    @Test
    void propagatesIoExceptionInsteadOfNullPointerWhenAllRetriesFail() throws Exception {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closedPort = socket.getLocalPort();
        }
        OkHttpClient client = loopbackClient(new OkhttpConfiguration());
        Request request = new Request.Builder()
                .url("https://yjsxt.gdut.edu.cn:" + closedPort + "/")
                .build();
        assertThrows(IOException.class, () -> client.newCall(request).execute());
    }

    private static OkHttpClient loopbackClient(OkhttpConfiguration config) {
        return config.okHttpClient().newBuilder()
                .proxy(Proxy.NO_PROXY)
                .dns(hostname -> List.of(InetAddress.getLoopbackAddress()))
                .build();
    }

    private static TestTlsServer startServer(String subjectDn, String sanSpec, String startDate) throws Exception {
        Path p12 = Files.createTempFile("gdut-tls-test-", ".p12");
        Files.deleteIfExists(p12);
        String password = "changeit";
        String keytool = Path.of(System.getProperty("java.home"), "bin", "keytool").toString();
        java.util.ArrayList<String> cmd = new java.util.ArrayList<>(List.of(
                keytool,
                "-genkeypair",
                "-alias", "server",
                "-keyalg", "RSA",
                "-keysize", "2048",
                "-storetype", "PKCS12",
                "-keystore", p12.toString(),
                "-storepass", password,
                "-keypass", password,
                "-dname", subjectDn,
                "-ext", "SAN=" + sanSpec,
                "-validity", startDate == null ? "7" : "1"
        ));
        if (startDate != null) {
            cmd.add("-startdate");
            cmd.add(startDate);
        }
        Process proc = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String out = new String(proc.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, proc.waitFor(), out);

        KeyStore ks = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(p12)) {
            ks.load(in, password.toCharArray());
        } finally {
            Files.deleteIfExists(p12);
        }

        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, password.toCharArray());

        SSLContext sslContext = SSLContext.getInstance("TLS");
        sslContext.init(kmf.getKeyManagers(), null, null);

        HttpsServer server = HttpsServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(sslContext));
        server.createContext("/", exchange -> {
            byte[] body = "ok".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        return new TestTlsServer(server);
    }

    private record TestTlsServer(HttpsServer server) implements AutoCloseable {
        int port() {
            return server.getAddress().getPort();
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}

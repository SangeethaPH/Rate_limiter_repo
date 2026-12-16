import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.concurrent.*;
import static java.nio.charset.StandardCharsets.UTF_8;

public class Lab {
    static final String SCRIPT = read("limit.lua");
    static final String PAGE = read("index.html");
    static String read(String path) {
        try { return Files.readString(Path.of(path)); }
        catch(IOException e) { throw new UncheckedIOException(e); }
    }
    record Decision(boolean allowed, int remaining, int retryMs) {}

    // Minimal RESP2 client for this one script's array of three integers.
    static Decision acquire(String key, String mode, int capacity, int seconds) throws IOException {
        try (Socket socket = new Socket()) {
            String host = System.getenv().getOrDefault("REDIS_HOST","127.0.0.1");
            socket.connect(new InetSocketAddress(host,6379),1000);
            socket.setSoTimeout(1500);
            var out = new BufferedOutputStream(socket.getOutputStream());
            String[] command = {"EVAL",SCRIPT,"1",key,mode,""+capacity,""+(seconds*1000)};
            out.write(("*"+command.length+"\r\n").getBytes(UTF_8));
            for (String part : command) {
                byte[] bytes = part.getBytes(UTF_8);
                out.write(("$"+bytes.length+"\r\n").getBytes(UTF_8));
                out.write(bytes);
                out.write("\r\n".getBytes(UTF_8));
            }
            out.flush();
            var in = new BufferedReader(new InputStreamReader(socket.getInputStream(),UTF_8));
            String header = in.readLine();
            if (!"*3".equals(header)) throw new IOException("Redis reply "+header);
            return new Decision(number(in)==1,number(in),number(in));
        }
    }
    static int number(BufferedReader in) throws IOException {
        String line = in.readLine();
        if (line==null || !line.matches(":[0-9]+")) throw new IOException("Invalid Redis reply");
        return Integer.parseInt(line.substring(1));
    }
    static void send(HttpExchange x,int code,String body) throws IOException {
        byte[] data = body.getBytes(UTF_8);
        x.sendResponseHeaders(code,data.length);
        x.getResponseBody().write(data);
    }
    static void handle(HttpExchange x) throws IOException {
        try (x) {
            var headers = x.getResponseHeaders();
            headers.set("Cache-Control","no-store");
            String origin = x.getRequestHeaders().getFirst("Origin");
            if (origin!=null && origin.matches("http://(localhost|127[.]0[.]0[.]1):808[01]"))
                headers.set("Access-Control-Allow-Origin",origin);
            String path = x.getRequestURI().getRawPath();
            if (path.equals("/")) {
                headers.set("Content-Type","text/html; charset=utf-8");
                send(x,200,PAGE);
                return;
            }
            if (!x.getRequestMethod().equals("POST") ||
                !path.matches("/hit/(token|fixed)/[1-9][0-9]?/[1-9][0-9]?/[a-zA-Z0-9_-]{1,40}")) {
                send(x,400,"Use POST /hit/token/5/10/alice");
                return;
            }
            String[] p = path.split("/");
            String key = "lab:"+path.substring(5).replace('/',':');
            headers.set("Content-Type","application/json");
            Decision d;
            try {
                d = acquire(key,p[2],Integer.parseInt(p[3]),Integer.parseInt(p[4]));
            } catch(IOException e) {
                System.err.println(e);
                send(x,503,"{\"error\":\"Redis unavailable\"}");
                return;
            }
            headers.set("X-RateLimit-Remaining",""+d.remaining());
            if (!d.allowed()) headers.set("Retry-After",""+((d.retryMs()+999)/1000));
            send(x,d.allowed()?200:429,
                "{\"remaining\":%d,\"retryMs\":%d,\"node\":%d}".formatted(
                    d.remaining(),d.retryMs(),x.getLocalAddress().getPort()));
        }
    }
    public static void main(String[] args) throws IOException {
        int port = Integer.parseInt(args[0]);
        var server = HttpServer.create(new InetSocketAddress(
            System.getenv().getOrDefault("BIND","127.0.0.1"),port),128);
        server.createContext("/",Lab::handle);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();
        System.out.println("http://localhost:"+port);
    }
}

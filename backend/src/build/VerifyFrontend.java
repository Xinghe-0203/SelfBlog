import org.jsoup.Jsoup;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** JDK 21 source-file launcher; build-only, never packaged in the application. */
final class VerifyFrontend {
    public static void main(String[] args) throws IOException {
        Path dist = Path.of(args[0]);
        Path staged = Path.of(args[1]);
        verifyFile(dist, staged, Path.of("index.html"));
        var document = Jsoup.parse(Files.readString(dist.resolve("index.html")));
        boolean entry = false;
        boolean styles = false;
        for (var element : document.select("script[src], link[rel=stylesheet], link[rel=modulepreload]")) {
            boolean script = element.is("script");
            String url = element.attr(script ? "src" : "href");
            if (!url.startsWith("/assets/")) continue;
            Path asset = Path.of(url.substring(1).split("[?#]", 2)[0]).normalize();
            if (!asset.startsWith("assets")) throw new IOException("Invalid frontend asset: " + url);
            verifyFile(dist, staged, asset);
            entry |= script && asset.toString().endsWith(".js");
            styles |= element.is("link[rel=stylesheet]") && asset.toString().endsWith(".css");
        }
        if (!entry || !styles) {
            throw new IOException("Expected a Vite entry script and stylesheet in frontend/dist/index.html. " +
                    "Run ./mvnw clean package -DskipTests without skipping npm.");
        }
    }

    private static void verifyFile(Path dist, Path staged, Path file) throws IOException {
        Path source = dist.resolve(file);
        Path target = staged.resolve(file);
        if (!Files.isRegularFile(source) || Files.size(source) == 0 || !Files.isRegularFile(target)
                || Files.mismatch(source, target) != -1) {
            throw new IOException("Missing, empty or mismatched frontend file: " + file +
                    ". Run ./mvnw clean package -DskipTests without skipping npm.");
        }
    }
}

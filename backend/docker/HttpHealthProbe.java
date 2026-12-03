import java.net.HttpURLConnection;
import java.net.URI;

public class HttpHealthProbe {
    public static void main(String[] args) throws Exception {
        var endpoint = (HttpURLConnection) URI.create(args[0]).toURL().openConnection();
        endpoint.setConnectTimeout(1000);
        endpoint.setReadTimeout(2000);
        if (endpoint.getResponseCode() != 200) {
            System.exit(1);
        }
    }
}

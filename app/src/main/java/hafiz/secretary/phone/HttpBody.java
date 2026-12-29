package hafiz.secretary.phone;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import okhttp3.ResponseBody;

final class HttpBody {
    private HttpBody() {}

    static String readJson(ResponseBody body,int maxBytes) throws IOException {
        if (body==null) throw new IOException("Missing HTTP response body");
        if (body.contentLength()>maxBytes || body.source().request(maxBytes+1L))
            throw new IOException("HTTP response exceeds size limit");
        return body.source().readString(StandardCharsets.UTF_8);
    }
}

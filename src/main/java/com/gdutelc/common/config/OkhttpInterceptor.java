package com.gdutelc.common.config;

import okhttp3.Interceptor;
import okhttp3.Request;
import okhttp3.Response;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.net.ssl.SSLException;
import java.io.IOException;

/**
 * @author Ymri
 * @version 1.0
 * @since 2023/9/29 21:46
 * OkhttpInterceptor
 */
class OkhttpInterceptor implements Interceptor {

    private final int maxRentry;// 最大重试次数

    public OkhttpInterceptor(int maxRentry) {
        this.maxRentry = maxRentry;
    }

    private static final Logger LOGGER = LoggerFactory.getLogger(OkhttpInterceptor.class);

    @Override
    public Response intercept(Chain chain) throws IOException {
        return retry(chain, 0);
    }

    Response retry(Chain chain, int retryCent) throws IOException {
        Request request = chain.request();
        try {
            LOGGER.debug("第" + (retryCent + 1) + "次执行下发NEF请求.");
            return chain.proceed(request);
        } catch (IOException | RuntimeException e) {
            LOGGER.error("请求 " + request.url() + " 出现异常：" + e.getMessage());
            if (maxRentry > retryCent && !(e instanceof SSLException)) {
                return retry(chain, retryCent + 1);
            }
            throw e;
        }
    }
}

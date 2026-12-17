package com.github.catvod;

/** Host side of the spider local proxy: jars ask where http://127.0.0.1:port/proxy is. */
public class Proxy {

    public static int getPort() {
        return com.muselee.harkplayer.spider.SpiderProxy.INSTANCE.port();
    }

    public static String getUrl() {
        return getUrl(true);
    }

    public static String getUrl(boolean local) {
        return "http://127.0.0.1:" + getPort() + "/proxy";
    }
}

package com.muselee.harkplayer.data

class Repository(private val fetch: suspend (String) -> String = Http::get) {

    suspend fun loadSubscription(url: String): SubscriptionConfig =
        SubscriptionParser.parse(fetch(url), baseUrl = url)

    suspend fun categories(site: Site): VodPage =
        MacCmsParser.parse(fetch(MacCmsApi.classUrl(site.api)), xml = site.type == 0)

    suspend fun list(site: Site, typeId: String?, page: Int): VodPage =
        MacCmsParser.parse(fetch(MacCmsApi.listUrl(site.api, typeId, page)), xml = site.type == 0)

    suspend fun search(site: Site, keyword: String): VodPage =
        MacCmsParser.parse(fetch(MacCmsApi.searchUrl(site.api, keyword)), xml = site.type == 0)

    suspend fun detail(site: Site, id: String): Vod? =
        MacCmsParser.parse(fetch(MacCmsApi.detailUrl(site.api, id)), xml = site.type == 0).videos.firstOrNull()

    suspend fun live(source: LiveSource): List<ChannelGroup> = LiveParser.parse(fetch(source.url))
}

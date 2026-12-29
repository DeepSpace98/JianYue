package com.example.newsapp.data

data class FeaturedSource(
    val feed: RssSource,
    val focus: String,
    val includedByDefault: Boolean = true,
    val publisherHost: String? = null
)

// For syndicated feeds the RSS endpoint and the publisher of the article differ.
val featuredSources = listOf(
    FeaturedSource(RssSource("新华网", "https://plink.anyfeeder.com/newscn/whxw", "要闻"),
        "国内外要闻与记者现场报道", publisherHost = "news.cn"),
    FeaturedSource(RssSource("中新网要闻", "https://www.chinanews.com.cn/rss/importnews.xml", "要闻"),
        "时政、社会与公共事务"),
    FeaturedSource(RssSource("澎湃新闻", "https://plink.anyfeeder.com/thepaper", "要闻"),
        "公共事件与城市观察", publisherHost = "thepaper.cn"),
    FeaturedSource(RssSource("南方周末", "https://plink.anyfeeder.com/infzm/news", "深度"),
        "调查报道与社会议题", publisherHost = "infzm.com"),
    FeaturedSource(RssSource("联合国新闻", "https://news.un.org/feed/subscribe/zh/news/all/rss.xml", "国际"),
        "国际事务与人道救援"),
    FeaturedSource(RssSource("中新财经", "https://www.chinanews.com.cn/rss/finance.xml", "财经"),
        "宏观经济与产业政策"),
    FeaturedSource(RssSource("香港政府新闻网", "https://www.news.gov.hk/tc/categories/finance/html/articlelist.rss.xml", "财经"),
        "财经政策与经济数据 · 繁体"),
    FeaturedSource(RssSource("科学网", "https://www.sciencenet.cn/xml/news-0.aspx?di=2", "科学"),
        "科研进展与科学家访谈"),
    FeaturedSource(RssSource("中新社·东西问", "https://www.chinanews.com.cn/rss/dxw.xml", "文化"),
        "历史、考古与跨文化访谈"),
    FeaturedSource(RssSource("中新网国际", "https://www.chinanews.com.cn/rss/world.xml", "国际"),
        "国际时事与驻外报道", false),
    FeaturedSource(RssSource("麻省理工科技评论", "https://www.technologyreview.com/feed/", "科技"),
        "前沿技术与科学报道 · 英文", false),
    FeaturedSource(RssSource("中新网图片", "https://www.chinanews.com.cn/rss/photo.xml", "影像"),
        "新闻摄影与纪实图集", false)
)

val starterSources = featuredSources.filter { it.includedByDefault }.map { it.feed }
val featuredByUrl = featuredSources.associateBy { it.feed.url.sourceKey() }

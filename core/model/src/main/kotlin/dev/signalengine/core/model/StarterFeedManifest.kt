package dev.signalengine.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class FeedManifest(
    val manifestVersion: String = "1.1",
    val sources: List<SourceConfig>,
)

object StarterFeedManifest {
    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
    }

    val sources: List<SourceConfig> = listOf(
        // Tier 1: OSS Discovery, Repos & Model Releases
        SourceConfig(
            id = "oss_projects_dev",
            name = "OpenSourceProjects.dev",
            tier = 1,
            url = "https://www.opensourceprojects.dev/",
            connectorType = ConnectorType.HTML_ADAPTER,
            trustWeight = 1.25,
            enabled = true,
        ),
        SourceConfig(
            id = "gh_trending_daily",
            name = "GitHub Trending",
            tier = 1,
            url = "https://github.com/trending?since=daily",
            connectorType = ConnectorType.HTML_ADAPTER,
            trustWeight = 1.30,
            enabled = true,
        ),
        SourceConfig(
            id = "hf_trending_models",
            name = "HF Trending Models",
            tier = 1,
            url = "https://huggingface.co/api/models?sort=trendingScore&direction=-1&limit=25",
            connectorType = ConnectorType.JSON_API,
            trustWeight = 1.20,
            enabled = true,
        ),
        SourceConfig(
            id = "github_blog_rss",
            name = "GitHub Blog",
            tier = 1,
            url = "https://github.blog/feed/",
            connectorType = ConnectorType.RSS,
            trustWeight = 1.20,
            enabled = true,
        ),

        // Tier 2: Engineering Aggregators & Community Velocity
        SourceConfig(
            id = "lobsters_rss",
            name = "Lobsters",
            tier = 2,
            url = "https://lobste.rs/rss",
            connectorType = ConnectorType.RSS,
            trustWeight = 1.25,
            enabled = true,
        ),
        SourceConfig(
            id = "hn_top_api",
            name = "Hacker News",
            tier = 2,
            url = "https://hacker-news.firebaseio.com/v0/topstories.json",
            connectorType = ConnectorType.FIREBASE_HN,
            trustWeight = 1.20,
            enabled = true,
        ),
        SourceConfig(
            id = "hn_show_api",
            name = "Show HN",
            tier = 2,
            url = "https://hacker-news.firebaseio.com/v0/showstories.json",
            connectorType = ConnectorType.FIREBASE_HN,
            trustWeight = 1.15,
            enabled = true,
        ),
        SourceConfig(
            id = "reddit_localllama",
            name = "r/LocalLLaMA",
            tier = 2,
            url = "https://www.reddit.com/r/LocalLLaMA/hot.rss",
            connectorType = ConnectorType.ATOM,
            trustWeight = 0.95,
            enabled = false,
        ),
        SourceConfig(
            id = "reddit_rust",
            name = "r/rust",
            tier = 2,
            url = "https://www.reddit.com/r/rust/hot.rss",
            connectorType = ConnectorType.ATOM,
            trustWeight = 0.95,
            enabled = false,
        ),

        // Tier 3: Systems, Cloud, Web, Mobile & Engineering Blogs
        SourceConfig(
            id = "lwn_rss",
            name = "LWN.net",
            tier = 3,
            url = "https://lwn.net/headlines/rss",
            connectorType = ConnectorType.RSS,
            trustWeight = 1.35,
            enabled = true,
        ),
        SourceConfig(
            id = "changelog_rss",
            name = "The Changelog",
            tier = 3,
            url = "https://changelog.com/feed",
            connectorType = ConnectorType.RSS,
            trustWeight = 1.15,
            enabled = true,
        ),
        SourceConfig(
            id = "phoronix_rss",
            name = "Phoronix",
            tier = 3,
            url = "https://www.phoronix.com/rss.php",
            connectorType = ConnectorType.RSS,
            trustWeight = 1.10,
            enabled = true,
        ),
        SourceConfig(
            id = "cloudflare_blog_rss",
            name = "Cloudflare Blog",
            tier = 3,
            url = "https://blog.cloudflare.com/rss/",
            connectorType = ConnectorType.RSS,
            trustWeight = 1.25,
            enabled = true,
        ),
        SourceConfig(
            id = "k8s_blog_rss",
            name = "Kubernetes Blog",
            tier = 3,
            url = "https://kubernetes.io/feed.xml",
            connectorType = ConnectorType.ATOM,
            trustWeight = 1.20,
            enabled = true,
        ),
        SourceConfig(
            id = "simon_willison_rss",
            name = "Simon Willison",
            tier = 3,
            url = "https://simonwillison.net/atom/everything/",
            connectorType = ConnectorType.ATOM,
            trustWeight = 1.20,
            enabled = true,
        ),
        SourceConfig(
            id = "web_dev_rss",
            name = "web.dev",
            tier = 3,
            url = "https://web.dev/static/blog/feed.xml",
            connectorType = ConnectorType.ATOM,
            trustWeight = 1.15,
            enabled = true,
        ),
        SourceConfig(
            id = "android_devs_rss",
            name = "Android Developers",
            tier = 3,
            url = "https://android-developers.googleblog.com/feeds/posts/default",
            connectorType = ConnectorType.ATOM,
            trustWeight = 1.15,
            enabled = true,
        ),

        // Tier 4: Research Papers & Benchmarks
        SourceConfig(
            id = "hf_daily_papers",
            name = "HF Daily Papers",
            tier = 4,
            url = "https://huggingface.co/api/daily_papers",
            connectorType = ConnectorType.JSON_API,
            trustWeight = 1.20,
            enabled = true,
        ),
        SourceConfig(
            id = "arxiv_cs_ai",
            name = "arXiv cs.AI",
            tier = 4,
            url = "https://rss.arxiv.org/rss/cs.AI",
            connectorType = ConnectorType.RSS,
            trustWeight = 1.05,
            enabled = false,
        ),
        SourceConfig(
            id = "arxiv_cs_se",
            name = "arXiv cs.SE",
            tier = 4,
            url = "https://rss.arxiv.org/rss/cs.SE",
            connectorType = ConnectorType.RSS,
            trustWeight = 1.05,
            enabled = false,
        ),

        // Tier 5: Security Advisories, CVEs & Supply Chain
        SourceConfig(
            id = "cisa_kev",
            name = "CISA KEV",
            tier = 5,
            url = "https://www.cisa.gov/sites/default/files/feeds/known_exploited_vulnerabilities.json",
            connectorType = ConnectorType.JSON_API,
            trustWeight = 1.45,
            enabled = true,
        ),
        SourceConfig(
            id = "the_hacker_news_rss",
            name = "The Hacker News",
            tier = 5,
            url = "https://thehackernews.com/feeds/posts/default",
            connectorType = ConnectorType.RSS,
            trustWeight = 1.20,
            enabled = true,
        ),
        SourceConfig(
            id = "project_zero_rss",
            name = "Google Project Zero",
            tier = 5,
            url = "https://googleprojectzero.blogspot.com/feeds/posts/default",
            connectorType = ConnectorType.ATOM,
            trustWeight = 1.35,
            enabled = true,
        ),
        SourceConfig(
            id = "osv_dev_advisories",
            name = "OSV.dev",
            tier = 5,
            url = "https://api.osv.dev/v1/query",
            connectorType = ConnectorType.JSON_API,
            trustWeight = 1.25,
            enabled = false,
        ),
    )

    val manifest: FeedManifest = FeedManifest(
        manifestVersion = "1.1",
        sources = sources,
    )

    fun enabledSources(): List<SourceConfig> = sources.filter { it.enabled }

    fun toJson(): String = json.encodeToString(manifest)
}

package com.lanpinggai.lan2fa.domain.model

data class ProviderTemplate(
    val id: String,
    val displayName: String,
    val aliases: String,
    val brandColorHex: String,
    val defaultType: OtpType = OtpType.TOTP,
    val defaultAlgorithm: OtpAlgorithm = OtpAlgorithm.SHA1,
    val defaultDigits: Int = 6,
    val defaultPeriod: Int = 30,
    val isSteam: Boolean = false,
    val defaultGroup: String = ""
)

/**
 * Exact 57 verified service providers matching Lan2FA Windows ProviderCatalog.cpp 1:1.
 * Every provider id maps directly to assets/providers/<id>.svg (and dark/<id>.svg when present).
 */
object ProviderCatalog {
    val DARK_VARIANT_IDS: Set<String> = setOf(
        "aws", "ea", "epicgames", "gitee", "github", "hotp_token", "notion",
        "okta", "okx", "openai", "oracle", "paypal", "playstation", "riotgames",
        "roblox", "steam", "stripe", "synology", "twitch", "ubisoft", "vercel",
        "x", "xbox"
    )

    val all: List<ProviderTemplate> = listOf(
        // 国内主流支持标准 TOTP / 虚拟 MFA 的云服务与平台 (7)
        ProviderTemplate("aliyun", "阿里云", "aliyun|alibaba|alibabacloud|阿里云|阿里巴巴", "#FF6A00", defaultGroup = "云服务"),
        ProviderTemplate("tencentcloud", "腾讯云", "tencentcloud|qcloud|腾讯云", "#0052D9", defaultGroup = "云服务"),
        ProviderTemplate("huaweicloud", "华为云", "huawei|huaweicloud|华为云", "#CF0A2C", defaultGroup = "云服务"),
        ProviderTemplate("baiducloud", "百度智能云", "baiducloud|bce|百度智能云|百度云", "#2932E1", defaultGroup = "云服务"),
        ProviderTemplate("feishu", "飞书", "feishu|lark|larksuite|飞书", "#3370FF", defaultGroup = "办公"),
        ProviderTemplate("gitee", "Gitee 码云", "gitee|码云", "#C71D23", defaultGroup = "开发"),
        ProviderTemplate("synology", "群晖 Synology", "synology|群晖|dsm", "#0066CC", defaultGroup = "云服务"),

        // 国际主流账号与云平台 (10)
        ProviderTemplate("github", "GitHub", "github", "#24292F", defaultGroup = "开发"),
        ProviderTemplate("google", "Google", "google|gmail|gcp|youtube", "#1A73E8", defaultGroup = "办公"),
        ProviderTemplate("microsoft", "Microsoft", "microsoft|outlook|office|live|hotmail|entra", "#0078D4", defaultGroup = "办公"),
        ProviderTemplate("azure", "Microsoft Azure", "azure|microsoftazure", "#0078D4", defaultGroup = "云服务"),
        ProviderTemplate("cloudflare", "Cloudflare", "cloudflare", "#F38020", defaultGroup = "云服务"),
        ProviderTemplate("aws", "AWS", "aws|amazon|amazonwebservices", "#FF9900", defaultGroup = "云服务"),
        ProviderTemplate("oracle", "Oracle Cloud", "oracle|oci", "#F80000", defaultGroup = "云服务"),
        ProviderTemplate("digitalocean", "DigitalOcean", "digitalocean", "#0080FF", defaultGroup = "云服务"),
        ProviderTemplate("hetzner", "Hetzner", "hetzner", "#D50C2D", defaultGroup = "云服务"),
        ProviderTemplate("namecheap", "Namecheap", "namecheap", "#DE3723", defaultGroup = "云服务"),

        // 开发与 AI 平台 (9)
        ProviderTemplate("gitlab", "GitLab", "gitlab", "#FC6D26", defaultGroup = "开发"),
        ProviderTemplate("bitbucket", "Bitbucket", "bitbucket|atlassian|jira", "#0052CC", defaultGroup = "开发"),
        ProviderTemplate("docker", "Docker", "docker|dockerhub", "#2496ED", defaultGroup = "开发"),
        ProviderTemplate("npm", "npm", "npm|npmjs", "#CB3837", defaultGroup = "开发"),
        ProviderTemplate("pypi", "PyPI", "pypi", "#3775A9", defaultGroup = "开发"),
        ProviderTemplate("vercel", "Vercel", "vercel", "#171717", defaultGroup = "开发"),
        ProviderTemplate("supabase", "Supabase", "supabase", "#3ECF8E", defaultGroup = "开发"),
        ProviderTemplate("jetbrains", "JetBrains", "jetbrains", "#000000", defaultGroup = "开发"),
        ProviderTemplate("openai", "OpenAI", "openai|chatgpt", "#10A37F", defaultGroup = "开发"),

        // 办公与效率 (6)
        ProviderTemplate("notion", "Notion", "notion", "#191919", defaultGroup = "办公"),
        ProviderTemplate("slack", "Slack", "slack", "#4A154B", defaultGroup = "办公"),
        ProviderTemplate("figma", "Figma", "figma", "#F24E1E", defaultGroup = "办公"),
        ProviderTemplate("zoom", "Zoom", "zoom", "#0B5CFF", defaultGroup = "办公"),
        ProviderTemplate("dropbox", "Dropbox", "dropbox", "#0061FF", defaultGroup = "办公"),
        ProviderTemplate("linkedin", "LinkedIn", "linkedin|领英", "#0A66C2", defaultGroup = "办公"),

        // 安全与密码管理 (5)
        ProviderTemplate("bitwarden", "Bitwarden", "bitwarden|vaultwarden", "#175DDC", defaultGroup = "安全"),
        ProviderTemplate("1password", "1Password", "1password", "#0A2D4D", defaultGroup = "安全"),
        ProviderTemplate("proton", "Proton", "proton|protonmail", "#6D4AFF", defaultGroup = "安全"),
        ProviderTemplate("okta", "Okta", "okta", "#007DC1", defaultGroup = "安全"),
        ProviderTemplate("hotp_token", "HOTP 硬件令牌", "hotp|yubikey|硬件令牌", "#008272", defaultType = OtpType.HOTP, defaultGroup = "安全"),

        // 社交与社区 (5)
        ProviderTemplate("discord", "Discord", "discord", "#5865F2", defaultGroup = "社交"),
        ProviderTemplate("x", "X (Twitter)", "twitter|x.com|x (twitter)", "#0F1419", defaultGroup = "社交"),
        ProviderTemplate("reddit", "Reddit", "reddit", "#FF4500", defaultGroup = "社交"),
        ProviderTemplate("facebook", "Facebook", "facebook|meta|instagram", "#0866FF", defaultGroup = "社交"),
        ProviderTemplate("twitch", "Twitch", "twitch", "#9146FF", defaultGroup = "社交"),

        // 金融与交易所 (6)
        ProviderTemplate("paypal", "PayPal", "paypal", "#003087", defaultGroup = "金融"),
        ProviderTemplate("stripe", "Stripe", "stripe", "#635BFF", defaultGroup = "金融"),
        ProviderTemplate("binance", "Binance (币安)", "binance|币安", "#D4A017", defaultGroup = "金融"),
        ProviderTemplate("okx", "OKX (欧易)", "okx|okex|欧易", "#121212", defaultGroup = "金融"),
        ProviderTemplate("coinbase", "Coinbase", "coinbase", "#0052FF", defaultGroup = "金融"),
        ProviderTemplate("kraken", "Kraken", "kraken", "#5741D9", defaultGroup = "金融"),

        // 游戏平台 (9)
        ProviderTemplate("steam", "Steam", "steam|steampowered", "#1B2838", defaultDigits = 5, isSteam = true, defaultGroup = "游戏"),
        ProviderTemplate("epicgames", "Epic Games", "epic|epicgames", "#2A2A2A", defaultGroup = "游戏"),
        ProviderTemplate("playstation", "PlayStation", "playstation|psn", "#003791", defaultGroup = "游戏"),
        ProviderTemplate("xbox", "Xbox", "xbox", "#107C10", defaultGroup = "游戏"),
        ProviderTemplate("nintendo", "Nintendo", "nintendo|任天堂", "#E60012", defaultGroup = "游戏"),
        ProviderTemplate("riotgames", "Riot Games", "riot|riotgames|拳头", "#D13639", defaultGroup = "游戏"),
        ProviderTemplate("roblox", "Roblox", "roblox", "#232527", defaultGroup = "游戏"),
        ProviderTemplate("ea", "EA", "ea.com|electronic arts", "#FF4747", defaultGroup = "游戏"),
        ProviderTemplate("ubisoft", "Ubisoft (育碧)", "ubisoft|uplay|育碧", "#0070FF", defaultGroup = "游戏")
    )

    private val byIdMap: Map<String, ProviderTemplate> = all.associateBy { it.id }

    fun findById(id: String?): ProviderTemplate? {
        if (id.isNullOrBlank()) return null
        return byIdMap[id.trim().lowercase()]
    }

    fun matchByIssuer(issuerOrName: String?): ProviderTemplate? {
        if (issuerOrName.isNullOrBlank()) return null
        val q = issuerOrName.trim().lowercase()

        for (p in all) {
            if (q == p.id || q == p.displayName.lowercase()) return p
        }

        var best: ProviderTemplate? = null
        var bestLen = 0
        for (p in all) {
            for (tok in p.aliases.split('|')) {
                if (tok.isEmpty()) continue
                val matched = if (tok.length <= 2) (q == tok) else q.contains(tok)
                if (matched && tok.length > bestLen) {
                    best = p
                    bestLen = tok.length
                }
            }
        }
        return best
    }

    fun hasDarkVariant(providerId: String): Boolean = DARK_VARIANT_IDS.contains(providerId.lowercase())

    fun assetUri(providerId: String, darkTheme: Boolean): String {
        val clean = providerId.lowercase()
        return if (darkTheme && hasDarkVariant(clean)) {
            "file:///android_asset/providers/dark/$clean.svg"
        } else {
            "file:///android_asset/providers/$clean.svg"
        }
    }
}

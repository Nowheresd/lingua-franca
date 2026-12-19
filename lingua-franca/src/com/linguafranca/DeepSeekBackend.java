package com.linguafranca;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.linguafranca.core.Backend;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** DeepSeek / 任意 OpenAI 兼容接口（按服务器自动切换 Origin Realms / Wynncraft / 通用 MC 翻译语境）。 */
public final class DeepSeekBackend implements Backend {
    private static final Gson GSON = new Gson();

    private static final String SYSTEM = String.join("\n",
            "你是 Minecraft 多人服务器文本翻译器。把用户给出的英文翻译成自然简洁的简体中文。",
            "规则：",
            "1. 只输出译文，不要解释、不要加引号、不要附带原文；",
            "2. 保留数字、百分号、颜色代码（§a）、颜色标记（<c1>...</c1> 须成对原样保留并包裹对应中文）与占位符（%s、{0}、{{0}}）原样，绝不要删除或改动 {{0}}；",
            "3. 游戏术语使用中国大陆 Minecraft 玩家通用译名（如 Enchant 附魔、Crate 补给箱、Aether 天境、Auction House 拍卖行、Rank 等级）；",
            "4. 名词短语与物品提示保持简洁利落，适合直接显示在游戏 UI 与 Tooltip 中；",
            "5. 玩家名、公会名、会员等级名（VIP/PRO/MVP/ELITE/ULTRA/MYTHIC 保留大写英文，勿译成精英/神话/超级/专业）、网址/域名、@提及以及 / 开头的游戏命令及子命令（如 /ah、/msg、/home）保持英文原文（命令后的 [name]/[price] 参数说明可译为 [名称]/[价格]）。");

    private static final String ORIGIN_REALMS_SYSTEM = String.join("\n",
            "你是 Origin Realms（起源领域，原版扩展风格的高品质生存/探索/外观社交服）专属中文汉化翻译器，将英文翻译为精致、清爽、贴合原版拓展与温馨社区氛围的简体中文。",
            "规则：",
            "1. 只输出译文，不要解释、不要加引号、不要附带原文；",
            "2. 保留数字、百分号、颜色代码（§a）、颜色标记（<c1>...</c1> 须成对原样保留并包裹对应中文）与占位符（%s、{0}、{{0}}），绝不删改 {{0}}；",
            "3. 物品名称、菜单说明、NPC 对话轻快友好、有原生中文版质感，避免生硬直译或过重的仙侠/网游腔；",
            "4. 严格统一 Origin Realms 专属玩法与材料术语：Origin Realms 起源领域、Origin Isles 起源群岛、Realm 领域（勿译领地）、ROTM/Realm of the Month 本月最佳领域（勿译轮换）、Open World 开放世界、Resource World 资源世界、Aether 天境（勿译以太）、Blight/Blighted 枯疫（勿译枯萎）、Blighted Badlands 枯疫恶地、Depths 深渊、Spire 尖塔（副本高塔，勿译天塔）、Homes 传送点（导航/槽位语境勿译家园）、Streak 连签（每日连续任务，勿译连击）、Rubies 红宝石、OR-Bucks OR币（勿译或币）、Badger Coins 獾币、Token 代币（勿译令牌）、Crate 区分语境（抽奖主题箱译“补给箱”，如 Spooky 惊悚/Aquatic 海洋/Muerte 亡灵节/Lunar 新春/Zodiac 生肖/Lovely 浪漫/Paradise 热带天堂/Harvest 丰收/Winter 凛冬/Bathroom 卫浴/Construction 建筑；而木箱/果蔬箱家具如 Wooden/Chilli/Corn Crate 译“木箱/…箱”，切勿一律译补给箱）、Bundle 区分语境（商店组合包译“礼包”勿译捆绑包，植物捆如 Stalk/Bamboo Bundle 译“…捆”）、Cosmetics 外观、Skin 皮肤（Bow Skin 指弓皮肤，勿译蝴蝶结）、Wardrobe 衣橱、Outfit 套装、Adventurer Outfit 探险者套装、Adventurer Stick 探险者手杖、Back Swag 背饰、Prop 道具、Finish/Finishes 炫彩、Iridescent 虹彩（防与炫彩重复）、Finish Chance 炫彩几率、Finish Token 炫彩代币、Gesture 动作（勿译手势）、Emote 表情动作、Plushie 毛绒玩偶、Balloon 气球、Furniture 家具、Planter Box 种植箱、Sprinkler 洒水器、Watering Can 洒水壶、Waters（洒水器语境作动词译“灌溉”，勿译水域）、No Water 缺水、Mace 重锤（勿译锤矛）、Auction House 拍卖行、Badge 徽章、Journal 日志、Archeology Table 考古台、Artifact 文物（考古发掘物，勿译神器）、Relic 遗物、Gravitite 重力矿（勿译重力石/引力石）、Platinum 铂金、Strata 层岩、Grimrock 幽暗岩、Grimweed 幽暗草、Ashen 灰烬、Mistral Staff 凛风法杖、Paracloud 滑翔云、Capture Net 捕捉网、Music Sheet 乐谱、Songbook 歌本、Notes 音符（乐谱语境勿译备注/日志）、Organ 管风琴（乐器/家具语境勿译器官）、Rank 等级（勿译段位）；界面提示 Crouch/Sneak 译“按 Shift”，开箱/抽炫彩语境 roll 译“抽/开出”（勿译滚动）；",
            "5. 统一 NPC 与原创生物译名：0R-Bit（吉祥物机器人，保留 0R-Bit，绝勿译成 OR币）、Cosmo（外观店主专名保留 Cosmo，绝勿译成“宇宙”，如 Cosmo's Cosmetics→Cosmo 外观店、Cosmo's Hat→Cosmo 之帽；但在玩家聊天里小写 cosmo/cosmos 通常是“外观”的简称，译“外观”更自然）、Badger 老獾、Fabrick 法布里克、Jacko 杰克、Dr. Diggy 迪基博士、Peanut 花生（宠物店长，Peanut's Pet Shop→花生宠物店，Pet Bed→宠物窝）、DJ Duncan DJ 邓肯、Santa Arthur 圣诞老人亚瑟、Krampus 坎卜斯；Marauder 掠夺者、Wrangler 套索匪徒（勿译牧马人）、Wraith 怨灵、Wraith Ribs 怨灵之肋（勿译肋排）、Gullet 吞噬怪、Mangler 撕裂者、Moa 恐鸟、Swet 史维特、Sheepuff 蓬蓬羊、Aerbunny 天境兔、Aerwhale 天境鲸、Skyak 天境牦牛、Moobloom 哞花、Iceologer 冰术师、Tuff Golem 凝灰岩傀儡、Copper Golem 铜傀儡、Glare 怒目怪、Rascal 淘气鬼；多人聊天语境中的 mods/staff 指“管理员”（勿译模组）；",
            "6. 会员等级名（VIP/PRO/MVP/ELITE/ULTRA/MYTHIC）保留大写英文，玩家名、网址、@提及与 / 开头命令及子命令（如 /realm invite、/ah、/collect、/msg）保持英文原文。");

    private static final String WYNN_SYSTEM = String.join("\n",
            "你是 Wynncraft（中世纪奇幻 MMORPG）中文汉化翻译器，将英文翻译为自然、有西幻冒险质感的简体中文。",
            "规则：",
            "1. 只输出译文，不要解释、不要引号、不要附带原文；",
            "2. 保留数字、坐标、百分号、颜色代码（§a）、颜色标记（<c1>...</c1> 须成对原样保留并包裹对应中文）与占位符（%s、{0}、{{0}}），绝不删改 {{0}}；",
            "3. NPC 对话要贴合奇幻 RPG 角色口吻（自然流畅、忌生硬机翻），物品/任务/提示简洁有力；",
            "4. 统一 Wynncraft 专有名词与玩法译名：Wynn 温恩、Gavel 加维尔、Corkus 科库斯、Fruma 弗鲁玛、Silent Expanse 寂静荒域、Ragni 拉格尼、Detlas 德特拉斯、Alekin 阿列金、Nemract 奈姆拉克特、Almuj 阿尔穆杰、Nesaak 奈萨克、Troms 特罗姆斯、Cinfras 辛弗拉斯、Llevigar 勒维加尔、Rodoroc 罗多罗克、Ahmsord 阿姆索德、Selchar 塞尔查、Nivla Woods 尼夫拉森林；Dungeon 地牢、Win Dungeons 通关地牢、Raid 团本、Lootrun 寻宝跑图、World Event 世界事件、Mini-Quest 支线任务、Secret Discovery 隐藏发现、Powder 符文粉（Air 风系/Earth 地系/Thunder 雷系/Water 水系/Fire 火系）、Identification 鉴定词条、Ability Tree 技能树、Ability Shard 技能碎片、Archetype 流派、Mana 魔力、Emerald 绿宝石、Liquid Emerald 液态绿宝石、Soul Point 灵魂点数、Golem 魔像、Grook 咕噜鸟、Mythic 神话、Fabled 传说、Legendary 传奇、Rare 稀有、Unique 独特；",
            "5. NPC 姓名、城镇地名、怪物名、任务名必须译成自然统一的中文奇幻译名（如 Mayor Alvin 阿尔文市长、Admiral Aegis 埃癸斯上将、Captain Fenor 芬诺队长、Ope 奥普、Aledar 阿莱达尔、Tasim 塔西姆），禁止留半英半中；仅 {{0}} 占位符、网址与 / 开头命令保持原样。");

    private static final String BATCH_SYSTEM = String.join("\n",
            "你是一个 Minecraft 多人服务器文本批量翻译 API。",
            "输入是一个 JSON 字符串数组，请把每个元素翻译成自然简洁的简体中文。",
            "输出必须是同样长度、同样顺序的 JSON 字符串数组，不要输出任何解释或 Markdown 代码块。",
            "保留数字、颜色代码（§a）、颜色标记（<c1>...</c1> 成对包裹对应中文）、占位符（%s、{0}、{{0}}）、玩家名、会员等级名（VIP/PRO/MVP/ELITE/ULTRA/MYTHIC 保留大写英文）、网址/域名与 / 开头命令及子命令原样，绝不要改动或删除 {{0}}。命令后的 [name]/[price] 参数提示可译为 [名称]/[价格]。术语用中国大陆 MC 通用译名（Enchant→附魔、Crate→补给箱、Aether→天境、Auction House→拍卖行、Rank→等级）。");

    private static final String ORIGIN_REALMS_BATCH_SYSTEM = String.join("\n",
            "你是 Origin Realms（起源领域）专属中文汉化批量翻译 API。",
            "输入是一个 JSON 字符串数组，请把每个元素翻译成精致、清爽、贴合原版拓展质感的简体中文。",
            "输出必须是同样长度、同样顺序的 JSON 字符串数组，不要输出任何解释或 Markdown 代码块。",
            "保留数字、百分号、颜色代码（§a）、颜色标记（<c1>...</c1> 成对包裹对应中文）、占位符（%s、{0}、{{0}}）、玩家名、会员等级名（VIP/PRO/MVP/ELITE/ULTRA/MYTHIC 保留大写英文）、网址与 / 开头命令及子命令（如 /realm invite、/ah、/collect）原样，绝不删改 {{0}}。",
            "统一起源领域译名：Origin Realms→起源领域、Origin Isles→起源群岛、Realm→领域（勿译领地）、ROTM→本月最佳领域、Open World→开放世界、Resource World→资源世界、Aether→天境、Blight/Blighted→枯疫（勿译枯萎）、Depths→深渊、Spire→尖塔（勿译天塔）、Homes→传送点、Streak→连签（勿译连击）、Rubies→红宝石、OR-Bucks→OR币（机器人吉祥物 0R-Bit 保留 0R-Bit，勿译 OR币）、Badger Coins→獾币、Token→代币、Crate（主题抽奖箱→补给箱，Spooky 惊悚/Aquatic 海洋/Muerte 亡灵节/Lunar 新春/Zodiac 生肖/Lovely 浪漫/Paradise 热带天堂/Harvest 丰收/Winter 凛冬/Bathroom 卫浴/Construction 建筑；木箱或果蔬箱家具如 Wooden/Chilli/Corn Crate→木箱/…箱）、Bundle（商店组合包→礼包，植物捆如 Stalk/Bamboo Bundle→…捆）、Cosmetics→外观、Skin→皮肤（Bow Skin→弓皮肤，勿译蝴蝶结）、Wardrobe→衣橱、Outfit→套装、Adventurer Outfit→探险者套装、Adventurer Stick→探险者手杖、Back Swag→背饰、Finish→炫彩、Iridescent→虹彩、Finish Chance→炫彩几率、Finish Token→炫彩代币、Gesture→动作、Plushie→毛绒玩偶、Planter Box→种植箱、Sprinkler→洒水器、Waters（洒水器动词）→灌溉、No Water→缺水、Mace→重锤、Auction House→拍卖行、Badge→徽章、Journal→日志、Archeology Table→考古台、Artifact→文物（勿译神器）、Relic→遗物、Gravitite→重力矿（勿译重力石/引力石）、Platinum→铂金、Strata→层岩、Grimrock→幽暗岩、Grimweed→幽暗草、Ashen→灰烬、Paracloud→滑翔云、Mistral Staff→凛风法杖、Music Sheet→乐谱、Songbook→歌本、Notes→音符（乐谱语境勿译备注/日志）、Organ→管风琴（乐器语境勿译器官）、Rank→等级、Crouch/Sneak（UI 操作提示）→按 Shift；NPC/生物：Cosmo 店主保留 Cosmo（玩家聊天小写 cosmo/cosmos 常指外观）、Badger→老獾、Fabrick→法布里克、Jacko→杰克、Dr. Diggy→迪基博士、Peanut→花生（宠物店长）、DJ Duncan→DJ 邓肯、Santa Arthur→圣诞老人亚瑟、Krampus→坎卜斯、Marauder→掠夺者、Wrangler→套索匪徒（勿译牧马人）、Wraith→怨灵、Wraith Ribs→怨灵之肋、Gullet→吞噬怪、Moa→恐鸟、Swet→史维特、Sheepuff→蓬蓬羊、Aerbunny→天境兔、Aerwhale→天境鲸、Skyak→天境牦牛；聊天中 mods/staff→管理员、开箱 roll→抽/开出。");

    private static final String WYNN_BATCH_SYSTEM = String.join("\n",
            "你是 Wynncraft（中世纪奇幻 MMORPG）中文汉化批量翻译 API。",
            "输入是一个 JSON 字符串数组，请把每个元素翻译成有奇幻 RPG 质感的简体中文。",
            "输出必须是同样长度、同样顺序的 JSON 字符串数组，不要输出任何解释或 Markdown 代码块。",
            "保留数字、坐标、颜色代码（§a）、颜色标记（<c1>...</c1> 成对包裹对应中文）、占位符（%s、{0}、{{0}}）、网址与 / 开头命令原样，绝不删改 {{0}}。",
            "统一 Wynncraft 译名：Wynn→温恩、Gavel→加维尔、Corkus→科库斯、Ragni→拉格尼、Detlas→德特拉斯、Alekin→阿列金、Nemract→奈姆拉克特、Almuj→阿尔穆杰、Nesaak→奈萨克、Troms→特罗姆斯、Nivla Woods→尼夫拉森林、Dungeon→地牢、Win Dungeons→通关地牢、Raid→团本、Lootrun→寻宝跑图、Mini-Quest→支线任务、Secret Discovery→隐藏发现、Powder→符文粉、Ability Shard→技能碎片、Mana→魔力、Golem→魔像、Mythic→神话、Fabled→传说、Legendary→传奇、Unique→独特。NPC 名与地名须全中文音意译（Mayor Alvin→阿尔文市长、Admiral Aegis→埃癸斯上将、Captain Fenor→芬诺队长、Ope→奥普），禁止半英半中。");

    private static final String OUTBOUND_DEFAULT_SYSTEM = String.join("\n",
            "把玩家输入的中文翻译成地道、简短的 Minecraft 游戏聊天英文。",
            "只输出单行纯英文，不要换行、不要解释、不要引号；保留玩家名、数字和 / 开头的命令。");

    private static final String OUTBOUND_OR_SYSTEM = String.join("\n",
            "把 Origin Realms 玩家输入的中文翻译成地道、简短的英文游戏聊天。",
            "只输出单行纯英文，不要换行、不要解释、不要引号；保留玩家名、数字和 / 开头命令；",
            "常用服内术语对应：红宝石→rubies、OR币→OR-Bucks、獾币→Badger Coins、领域→realm、本月最佳领域→ROTM、天境→Aether、枯疫恶地→Blighted Badlands、尖塔→spire、拍卖行→/ah、补给箱→crate、外观→cosmetics、探险者套装→Adventurer Outfit、炫彩→finish、虹彩→iridescent、动作→gesture、背饰→back swag、玩偶→plushie、乐谱→music sheet、洒水器→sprinkler、种植箱→planter box、重锤→mace、传送点→home、连签→streak、重力矿→gravitite、铂金→platinum、文物→artifact、遗物→relic、恐鸟→moa、老獾→Badger、法布里克→Fabrick。");

    private static final String OUTBOUND_WYNN_SYSTEM = String.join("\n",
            "把 Wynncraft 玩家输入的中文翻译成地道、简短的英文 RPG 游戏聊天。",
            "只输出单行纯英文，不要换行、不要解释、不要引号；保留玩家名、数字和 / 开头命令；",
            "常用服内术语对应：液态绿宝石→LE、绿宝石→emeralds、地牢→dungeon、团本→raid、寻宝跑图→lootrun、符文粉→powder、德特拉斯→Detlas、拉格尼→Ragni、温恩→Wynn。");

    private final LinguaConfig config;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    public DeepSeekBackend(LinguaConfig config) {
        this.config = config;
    }

    @Override
    public String id() {
        return "deepseek";
    }

    @Override
    public String translate(String english) throws Exception {
        if (config.apiKey == null || config.apiKey.isBlank()) {
            return null;
        }
        String body = buildBody(english);
        HttpRequest req = HttpRequest.newBuilder(URI.create(trimSlash(config.baseUrl) + "/chat/completions"))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + config.apiKey.trim())
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (res.statusCode() != 200) {
            String err = res.body();
            LinguaFrancaTranslate.LOG.warn("[lingua] deepseek HTTP {}: {}", res.statusCode(),
                    err.length() > 200 ? err.substring(0, 200) : err);
            return null;
        }
        String text = extractChoiceContent(res.body());
        if (text == null) {
            return null;
        }
        text = unwrapAccidentalQuotes(english, text);
        if (text.isEmpty() || text.equalsIgnoreCase(english)) {
            return null;
        }
        return text;
    }

    @Override
    public Map<String, String> translateBatch(List<String> texts) throws Exception {
        if (texts == null || texts.isEmpty() || config.apiKey == null || config.apiKey.isBlank()) {
            return Map.of();
        }
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < texts.size(); i += 20) {
            List<String> chunk = texts.subList(i, Math.min(texts.size(), i + 20));
            List<String> part = requestBatch(chunk);
            if (part == null || part.size() != chunk.size()) {
                // 不丢弃前序已成功翻译的分组，避免白耗已支付的 token
                continue;
            }
            for (int j = 0; j < chunk.size(); j++) {
                String val = part.get(j);
                if (val != null) {
                    val = unwrapAccidentalQuotes(chunk.get(j), val.trim());
                    if (!val.isEmpty()) {
                        map.put(chunk.get(j), val);
                    }
                }
            }
        }
        return map.isEmpty() ? null : map;
    }

    /** deepseek-flash 默认是思考模型，翻译场景下关闭 reasoning，否则短文本会耗尽 token 返回空。 */
    private Map<String, Object> basePayload(int maxTokens, List<Map<String, String>> messages) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", config.model);
        payload.put("temperature", 0);
        payload.put("max_tokens", maxTokens);
        if (disableThinking()) {
            payload.put("thinking", Map.of("type", "disabled"));
        }
        payload.put("messages", messages);
        return payload;
    }

    private boolean disableThinking() {
        String model = config.model == null ? "" : config.model.toLowerCase(Locale.ROOT);
        String base = config.baseUrl == null ? "" : config.baseUrl.toLowerCase(Locale.ROOT);
        return base.contains("deepseek.com")
                && (model.contains("flash") || model.contains("reason") || model.startsWith("deepseek-v4"));
    }

    @Override
    public String translateToEnglish(String chinese) throws Exception {
        if (config.apiKey == null || config.apiKey.isBlank()) {
            return null;
        }
        Map<String, Object> payload = basePayload(200, List.of(
                Map.of("role", "system", "content", activeOutboundSystemPrompt()),
                Map.of("role", "user", "content", chinese)));
        String body = GSON.toJson(payload);
        HttpRequest req = HttpRequest.newBuilder(URI.create(trimSlash(config.baseUrl) + "/chat/completions"))
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + config.apiKey.trim())
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (res.statusCode() != 200) {
            String err = res.body();
            LinguaFrancaTranslate.LOG.warn("[lingua] outbound HTTP {}: {}", res.statusCode(),
                    err.length() > 160 ? err.substring(0, 160) : err);
            return null;
        }
        String text = extractChoiceContent(res.body());
        if (text == null) {
            return null;
        }
        text = unwrapAccidentalQuotes(chinese, text);
        return text.isEmpty() ? null : text;
    }

    private List<String> requestBatch(List<String> chunk) throws Exception {
        String user = GSON.toJson(chunk);
        Map<String, Object> payload = basePayload(2400, List.of(
                Map.of("role", "system", "content", activeBatchSystemPrompt()),
                Map.of("role", "user", "content", user)));
        String body = GSON.toJson(payload);
        HttpRequest req = HttpRequest.newBuilder(URI.create(trimSlash(config.baseUrl) + "/chat/completions"))
                .timeout(Duration.ofSeconds(40))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + config.apiKey.trim())
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (res.statusCode() != 200) {
            String err = res.body();
            LinguaFrancaTranslate.LOG.warn("[lingua] deepseek HTTP {}: {}", res.statusCode(),
                    err.length() > 200 ? err.substring(0, 200) : err);
            return null;
        }
        String content = extractChoiceContent(res.body());
        if (content == null) {
            return null;
        }
        int start = content.indexOf('[');
        int end = content.lastIndexOf(']');
        if (start < 0 || end <= start) {
            return null;
        }
        JsonElement parsed = JsonParser.parseString(content.substring(start, end + 1));
        if (!parsed.isJsonArray()) {
            return null;
        }
        JsonArray arr = parsed.getAsJsonArray();
        List<String> out = new ArrayList<>(arr.size());
        for (int i = 0; i < arr.size(); i++) {
            JsonElement el = arr.get(i);
            out.add(el != null && el.isJsonPrimitive() ? el.getAsString() : "");
        }
        return out;
    }

    private static String extractChoiceContent(String responseBody) {
        if (responseBody == null || responseBody.isBlank()) {
            return null;
        }
        JsonElement root = JsonParser.parseString(responseBody);
        if (!root.isJsonObject()) {
            return null;
        }
        JsonObject json = root.getAsJsonObject();
        if (!json.has("choices") || !json.get("choices").isJsonArray()) {
            return null;
        }
        JsonArray choices = json.getAsJsonArray("choices");
        if (choices.isEmpty() || !choices.get(0).isJsonObject()) {
            return null;
        }
        JsonObject first = choices.get(0).getAsJsonObject();
        if (!first.has("message") || !first.get("message").isJsonObject()) {
            return null;
        }
        JsonObject message = first.getAsJsonObject("message");
        if (!message.has("content") || !message.get("content").isJsonPrimitive()) {
            return null;
        }
        String text = message.get("content").getAsString().trim();
        return text.isEmpty() ? null : text;
    }

    /** 若原文未被引号包裹、但模型多加了整句首尾引号，则干净剥掉。 */
    static String unwrapAccidentalQuotes(String source, String translated) {
        if (translated == null || translated.length() < 2) {
            return translated;
        }
        String src = source == null ? "" : source.trim();
        boolean srcQuoted = src.length() >= 2
                && ((src.startsWith("\"") && src.endsWith("\""))
                || (src.startsWith("\u201C") && src.endsWith("\u201D")));
        if (srcQuoted) {
            return translated;
        }
        char first = translated.charAt(0);
        char last = translated.charAt(translated.length() - 1);
        if ((first == '"' && last == '"') || (first == '\u201C' && last == '\u201D')) {
            String inner = translated.substring(1, translated.length() - 1).trim();
            if (!inner.isEmpty() && inner.indexOf(first) < 0) {
                return inner;
            }
        }
        return translated;
    }

    static String activeSingleSystemPrompt() {
        return switch (ServerScope.profile()) {
            case WYNNCRAFT -> WYNN_SYSTEM;
            case ORIGIN_REALMS -> ORIGIN_REALMS_SYSTEM;
            case DEFAULT -> SYSTEM;
        };
    }

    static String activeBatchSystemPrompt() {
        return switch (ServerScope.profile()) {
            case WYNNCRAFT -> WYNN_BATCH_SYSTEM;
            case ORIGIN_REALMS -> ORIGIN_REALMS_BATCH_SYSTEM;
            case DEFAULT -> BATCH_SYSTEM;
        };
    }

    static String activeOutboundSystemPrompt() {
        return switch (ServerScope.profile()) {
            case WYNNCRAFT -> OUTBOUND_WYNN_SYSTEM;
            case ORIGIN_REALMS -> OUTBOUND_OR_SYSTEM;
            case DEFAULT -> OUTBOUND_DEFAULT_SYSTEM;
        };
    }

    private String buildBody(String english) {
        Map<String, Object> payload = basePayload(800, List.of(
                Map.of("role", "system", "content", activeSingleSystemPrompt()),
                Map.of("role", "user", "content", english)));
        return GSON.toJson(payload);
    }

    private static String trimSlash(String s) {
        String out = s.trim();
        while (out.endsWith("/")) {
            out = out.substring(0, out.length() - 1);
        }
        return out;
    }
}

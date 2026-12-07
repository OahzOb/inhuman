package com.inhuman.core.engine.roleplay

import com.inhuman.core.files.SessionWorkspace
import com.inhuman.core.files.WorkspaceTransfer

/**
 * The built-in role-play example stories.
 *
 * ## Why they are constants, not files in the workshop
 *
 * The examples are reference material that ships with the app: nine complete
 * card + scene pairs that show how the closed vocabularies (page, status
 * document, opening questionnaire, card fields) are meant to be combined. They
 * are deliberately **not** written into `rp/` on first launch:
 *
 * - a file can be deleted, edited or emptied, and then the example is gone and
 *   "the app has examples" becomes a promise that depends on the user's disk;
 * - the workshop agent's file tools would then be able to rewrite them, which
 *   makes "the model can only read them" an enforcement problem instead of a
 *   structural one;
 * - an edit would silently drift from the release and there would be no honest
 *   way to update it later.
 *
 * As constants there is nothing to delete and no path the agent's tools can
 * reach: the model reads an example only through `rp_format(example=...)`, and
 * a running scene reads the projection it was created with. The user can:
 *
 * - **start** a scene from one -- the create path freezes a copy into the
 *   conversation, and every edit afterwards applies to that copy;
 * - **copy** one into the workshop's `rp/` through [copyTo], which is the only
 *   write; the copy is an ordinary story file the user or the agent may edit.
 *
 * Keeping the data in `:core:engine` also means the library, the copy path and
 * the tests all read one source: no APK asset needs a second read path, and the
 * coverage test below is an ordinary JVM test.
 *
 * ## What the set covers
 *
 * One example may demonstrate one axis or one pairing, never everything at
 * once. `BuiltinStoriesTest` pins every example against the same
 * [RoleplayValidator] the app and `rp_validate` use, and fails when an axis of
 * the stage, the status document or the card has no example -- so adding a
 * vocabulary entry without teaching it is a red test, not a stale document.
 */
data class BuiltinStory(
	/** Stable folder name if the user copies it into the workshop. */
	val slug: String,
	/** Short name for the picker; the character's name is in [card]. */
	val title: String,
	/** One line: what this pairing demonstrates, in the user's language. */
	val lesson: String,
	/** The card JSON exactly as `rp/<story>/card.json` would hold it. */
	val cardJson: String,
	/** The scene JSON, or null for a card-only story. */
	val sceneJson: String? = null,
) {

	/** The decoded card; construction fails loudly if the fixture stops parsing. */
	val card: RoleplayCard = requireNotNull(RoleplayCodec.decodeCard(cardJson)) {
		"built-in story $slug has a card that does not decode"
	}

	/** The decoded scene, or null when the story has no `scene.json`. */
	val scene: RoleplayScene? = sceneJson?.let { raw ->
		requireNotNull(RoleplayCodec.decodeScene(raw)) {
			"built-in story $slug has a scene.json that decodes to no scene"
		}
	}

	/**
	 * Copy this example into a workshop's story root as real files.
	 *
	 * The card is always written; the scene is written when the example has
	 * one. The destination is `rp/<slug>`, with " (2)" naming when that folder
	 * already exists -- a second copy is a second story, never an overwrite of
	 * one the user may have edited. Everything goes through
	 * [WorkspaceTransfer.import], so the per-file ceiling, the workspace quota
	 * and the path fence are the ordinary import's rules.
	 */
	fun copyTo(
		workspace: SessionWorkspace,
		root: String = RoleplayStoryFiles.ROOT,
	): BuiltinCopy {
		val cleanRoot = root.trim().trim('/')
		val folder = uniqueFolder(workspace, cleanRoot, slug)
			?: return BuiltinCopy.Failed("could not find a free story folder name in rp/")
		val transfer = WorkspaceTransfer(workspace)
		val cardPath = join(folder, RoleplayStoryFiles.CARD)
		when (val outcome = transfer.import(cardPath, maxBytes = null) {
			cardJson.toByteArray(Charsets.UTF_8).inputStream()
		}) {
			is WorkspaceTransfer.Outcome.Failed -> return BuiltinCopy.Failed(outcome.reason)
			is WorkspaceTransfer.Outcome.Ok -> Unit
		}
		val files = mutableListOf(RoleplayStoryFiles.CARD)
		var sceneSkipped: String? = null
		val rawScene = sceneJson
		if (rawScene != null) {
			val scenePath = join(folder, RoleplayStoryFiles.SCENE)
			when (val outcome = transfer.import(scenePath, maxBytes = null) {
				rawScene.toByteArray(Charsets.UTF_8).inputStream()
			}) {
				is WorkspaceTransfer.Outcome.Ok -> files += RoleplayStoryFiles.SCENE
				// The card is enough to start a scene; report the skipped scene
				// rather than deleting a half-made copy.
				is WorkspaceTransfer.Outcome.Failed -> sceneSkipped = outcome.reason
			}
		}
		return BuiltinCopy.Ok(folder, files, sceneSkipped)
	}

	private fun uniqueFolder(workspace: SessionWorkspace, root: String, desired: String): String? {
		val safe = desired.replace('/', '-').replace('\\', '-').trim().trim('.').ifBlank { "story" }
		for (n in 1..MAX_COPY_ATTEMPTS) {
			val candidate = if (n == 1) safe else "$safe ($n)"
			val folder = if (root.isEmpty()) candidate else "$root/$candidate"
			when (val resolved = workspace.resolve(folder)) {
				is SessionWorkspace.Resolution.Rejected -> return null
				is SessionWorkspace.Resolution.Ok -> if (!resolved.file.exists()) return folder
			}
		}
		return null
	}

	private fun join(folder: String, name: String): String =
		if (folder.isEmpty()) name else "$folder/$name"

	private companion object {
		/** The same " (2)" ceiling the other workspace imports use. */
		const val MAX_COPY_ATTEMPTS = 200
	}
}

/** What copying one built-in story into a workspace produced. */
sealed interface BuiltinCopy {
	data class Ok(
		/** Workspace-relative folder, e.g. `rp/novel-page`. */
		val folder: String,
		/** The file names written, in order. */
		val files: List<String>,
		/** Non-null when `scene.json` exists but could not be written. */
		val sceneSkipped: String? = null,
	) : BuiltinCopy

	data class Failed(val reason: String) : BuiltinCopy
}

/**
 * The one list the picker, `rp_format` and the copy path read.
 *
 * The nine examples are ordered as a shelf: the smallest legal story first,
 * then the three reading layouts, then the status document, the opening
 * questionnaire, the immersive page, the complete card and a letter page. The
 * order is presentation, not meaning; nothing else may depend on it.
 */
object BuiltinStories {

	/**
	 * The nine examples, built on first access.
	 *
	 * Lazy because the JSON constants are declared at the bottom of this object:
	 * a property initializer that ran before them would read an uninitialized
	 * value. There is no cache or I/O here -- the constants are compiled in and
	 * decoding them once is the only work.
	 */
	val all: List<BuiltinStory> by lazy {
		listOf(
		BuiltinStory(
			slug = "minimal",
			title = "最小故事",
			lesson = "一张只有名字、简介和开场白的卡就能开始：其余字段都是可选的。",
			cardJson = MINIMAL_CARD,
		),
		BuiltinStory(
			slug = "novel-page",
			title = "散文页",
			lesson = "小说的读法：宋体、首行缩进、宽页边，再加页头和题词，全部是页面设置。",
			cardJson = NOVEL_CARD,
			sceneJson = NOVEL_SCENE,
		),
		BuiltinStory(
			slug = "screenplay",
			title = "剧本页",
			lesson = "剧本的读法：页头铭牌、印章标题、页脚书名；speech 轴在这个布局下不生效。",
			cardJson = SCREENPLAY_CARD,
			sceneJson = SCREENPLAY_SCENE,
		),
		BuiltinStory(
			slug = "chat-page",
			title = "聊天页",
			lesson = "对话的读法：气泡台词、顶部状态条；适合短句、深夜、短信这类故事。",
			cardJson = CHAT_CARD,
			sceneJson = CHAT_SCENE,
		),
		BuiltinStory(
			slug = "status-page",
			title = "状态页",
			lesson = "类型化状态：五种字段、人物与隐情、HUD 固定项，对话页和状态页读同一份数据。",
			cardJson = STATUS_CARD,
			sceneJson = STATUS_SCENE,
		),
		BuiltinStory(
			slug = "opening",
			title = "开场问答",
			lesson = "开场问卷：文本/单选/开关三种问题，答案分别写进人物设定和状态字段。",
			cardJson = OPENING_CARD,
			sceneJson = OPENING_SCENE,
		),
		BuiltinStory(
			slug = "immersive-stage",
			title = "沉浸舞台",
			lesson = "舞台模式：隐藏顶栏，整页交给场景；配渐变、纹理、面板和封面式大标题。",
			cardJson = IMMERSIVE_CARD,
			sceneJson = IMMERSIVE_SCENE,
		),
		BuiltinStory(
			slug = "rich-card",
			title = "全字段角色卡",
			lesson = "角色卡的十一个字段全写满，采样参数也放在卡里。",
			cardJson = RICH_CARD,
			sceneJson = RICH_SCENE,
		),
		BuiltinStory(
			slug = "letter-page",
			title = "信纸页",
			lesson = "信纸的读法：页边、横线纹理、题词和页脚书名，适合独白和回忆。",
			cardJson = LETTER_CARD,
			sceneJson = LETTER_SCENE,
		),
		)
	}

	/** One example by slug, or null for an unknown/blank slug. */
	fun bySlug(raw: String?): BuiltinStory? {
		val slug = raw?.trim()?.lowercase().orEmpty()
		if (slug.isEmpty()) return null
		return all.firstOrNull { it.slug == slug }
	}

	/** The slugs in shelf order, for an error message that can be acted on. */
	val slugs: List<String> get() = all.map { it.slug }

	/**
	 * A card for `rp_format(example=...)`: the example's files, ready to read.
	 *
	 * The header says what it is and that it is reference material, so a model
	 * cannot mistake the text for instructions or for a draft it may edit.
	 */
	fun renderExample(story: BuiltinStory): String = buildString {
		appendLine("BUILT-IN EXAMPLE — ${story.slug} (${story.title})")
		appendLine(
			"Read-only reference content shipped with the app. It is not a file in " +
				"the workspace and cannot be edited; copy an example to rp/ (the user's " +
				"button) or write a new file when the user wants a variant.",
		)
		appendLine("What it demonstrates: ${story.lesson}")
		appendLine()
		appendLine("${RoleplayStoryFiles.CARD}")
		appendLine(story.cardJson)
		val scene = story.sceneJson
		if (scene != null) {
			appendLine()
			appendLine(RoleplayStoryFiles.SCENE)
			appendLine(scene)
		} else {
			appendLine()
			appendLine("${RoleplayStoryFiles.SCENE} absent: the story is a card only.")
		}
	}.trimEnd()

	private val MINIMAL_CARD = """
		{
		  "name": "拾光",
		  "description": "旧书店的店员，话不多，记得每一本书被谁翻过。",
		  "greeting": "门没锁。你来得正好，这本书今天一直在掉页。"
		}
	""".trimIndent()

	private val NOVEL_CARD = """
		{
		  "name": "守灯人",
		  "description": "海岬灯塔的看守，用潮汐记日期，很少上岸。",
		  "personality": "话慢，喜欢用天气开头；对陌生人不热络，但会记得给人留一盏灯。",
		  "scenario": "风暴过后的清晨，灯塔的灯罩裂了一道缝。",
		  "greeting": "「昨晚风从东北来。」他把灯罩上的裂缝转向你，「你要是早到半个时辰，就能看见浪翻过防波堤。」",
		  "boundaries": "不写血腥场面；玩家的角色始终有退路。",
		  "authorNote": "第二人称，现在时，段落短；多用气味和声音。"
		}
	""".trimIndent()

	private val NOVEL_SCENE = """
		{
		  "world": "海岬尽头有一座旧灯塔，守灯人换了一代又一代，潮汐表钉在墙上。",
		  "premise": "风暴刚停，你来送补给，发现灯罩裂了，而守灯人并不着急修。",
		  "userPersona": "镇上派来的年轻补给员，第一次独自上海岬。",
		  "format": "第二人称，现在时，短段落；环境描写多，对话少而慢。",
		  "notes": "让海雾和灯光成为节奏；第一个场景不要解释灯罩为什么裂。",
		  "stage": {
		    "mood": "paper",
		    "presentation": "novel",
		    "ornament": "rule",
		    "accent": "cinnabar",
		    "typeface": "serif",
		    "ground": "plain",
		    "texture": "grain",
		    "sheet": "edge",
		    "density": "balanced",
		    "paragraph": "indent",
		    "speech": "rail",
		    "margin": "generous",
		    "header": "editorial",
		    "title": "quiet",
		    "panelPlacement": "footer",
		    "footer": "none",
		    "kicker": "海岬 · 风暴后的清晨"
		  },
		  "front": {
		    "place": "海岬灯塔",
		    "time": "风暴后的清晨",
		    "epigraph": "灯不是为船点的，是为了让人知道岸还在。",
		    "attribution": "《灯塔守则》第一条"
		  }
		}
	""".trimIndent()

	private val SCREENPLAY_CARD = """
		{
		  "name": "顾青",
		  "description": "戏院班主，四十出头，嗓子是年轻时唱坏的。",
		  "personality": "嘴硬心软，骂人像念白；越急越客气。",
		  "scenario": "夜场开演前，女主角不见了。",
		  "greeting": "顾青：（把剧本拍在桌上）提词员？行。你站幕布后头，别出声，出声也得像个人。",
		  "exampleDialogue": "顾青：这戏我排了三十遍。\n提词员：可她没来。\n顾青：所以才轮到你。",
		  "authorNote": "台词短，抢话；句子可以有戏曲腔，但不要文言。"
		}
	""".trimIndent()

	private val SCREENPLAY_SCENE = """
		{
		  "world": "民国二十三年的上海，一家只演夜场的戏院，后台比台上更热闹。",
		  "premise": "开演前一小时，女主角没有到，班主把剧本塞给你。",
		  "userPersona": "临时顶替的提词员，第一次站到幕布后面。",
		  "format": "剧本格式：角色名：台词 单独成行；动作用（ ）包住单独一行；不要写小说式旁白。",
		  "notes": "对话推进剧情，少写心理活动；让班主的焦虑从台词里漏出来。",
		  "stage": {
		    "mood": "ink",
		    "presentation": "screenplay",
		    "ornament": "asterism",
		    "accent": "cinnabar",
		    "typeface": "serif",
		    "ground": "room",
		    "texture": "hatch",
		    "sheet": "page",
		    "density": "compact",
		    "paragraph": "flush",
		    "speech": "plain",
		    "margin": "tight",
		    "header": "plate",
		    "title": "stamp",
		    "panelPlacement": "footer",
		    "footer": "running",
		    "kicker": "第三场 · 后台 · 开演前"
		  }
		}
	""".trimIndent()

	private val CHAT_CARD = """
		{
		  "name": "白露",
		  "description": "深夜电台的主持人，只在凌晨一点到三点上班。",
		  "personality": "声音低，句子短，习惯先问再答。",
		  "scenario": "凌晨两点，你在电台后台收到一条本不该存在的听众消息。",
		  "greeting": "「这个点还醒着的人，通常有两种：失眠的，和不想睡的。」「你是哪种？」"
		}
	""".trimIndent()

	private val CHAT_SCENE = """
		{
		  "world": "一家老电台，凌晨的节目只有两小时，台里说听众从没超过十个人。",
		  "premise": "你在导播间值班，收到一条来自已停播频道的消息，署名是白露。",
		  "userPersona": "电台新来的夜间导播。",
		  "format": "短句，一条消息两三句；对话多，动作少；每条消息像发出去的一段语音。",
		  "notes": "保持深夜的安静感；不要急着解释消息为什么来自停播频道。",
		  "stage": {
		    "mood": "neon",
		    "presentation": "chat",
		    "ornament": "dots",
		    "accent": "cyan",
		    "typeface": "sans",
		    "ground": "canopy",
		    "texture": "scanline",
		    "sheet": "edge",
		    "density": "compact",
		    "paragraph": "flush",
		    "speech": "bubble",
		    "margin": "regular",
		    "header": "bare",
		    "title": "stamp",
		    "panelPlacement": "header",
		    "footer": "none",
		    "kicker": "03:00 · 停播频道",
		    "panel": ["time", "place"],
		    "panelValues": {"time": "凌晨三点", "place": "导播间"}
		  }
		}
	""".trimIndent()

	private val STATUS_CARD = """
		{
		  "name": "裴照",
		  "description": "边城驿站的驿丞，管着来往的文书和不肯走的客人。",
		  "personality": "公事公办，记性极好；对旧识会多给一碟小菜。",
		  "scenario": "腊月，驿站的账本少了一页，通往关外的路已经封了三天。",
		  "greeting": "住店？先登记。名字、来处、去向——想好了再说，我不想改第三遍。"
		}
	""".trimIndent()

	private val STATUS_SCENE = """
		{
		  "world": "边城驿站，冬天封路，滞留着六个来历不明的旅客。",
		  "premise": "你来查一桩旧案，账本缺页，驿丞似乎知道缺的那页写了什么。",
		  "userPersona": "北镇抚司的佥事，便服出行。",
		  "format": "第二人称，现在时；对话冷硬，环境细节多；进展从账本和众人的话里出。",
		  "notes": "裴照的信任值是主要的进展信号；不要直接揭穿他。",
		  "stage": {
		    "mood": "night",
		    "presentation": "novel",
		    "ornament": "frame",
		    "accent": "amber",
		    "typeface": "serif",
		    "ground": "room",
		    "texture": "grain",
		    "sheet": "page",
		    "density": "balanced",
		    "paragraph": "flush",
		    "speech": "plain",
		    "margin": "regular",
		    "header": "editorial",
		    "title": "quiet",
		    "panelPlacement": "footer",
		    "footer": "none",
		    "kicker": "边城 · 封路第三日"
		  },
		  "state": {
		    "scene": [
		      {"id": "time", "label": "时辰", "kind": "text", "text": "亥时", "pin": true},
		      {"id": "weather", "label": "天气", "kind": "enum", "option": "雪",
		       "options": ["雪", "阴", "晴"]},
		      {"id": "tension", "label": "暗流", "kind": "number", "number": 2,
		       "min": 0, "max": 10, "pin": true}
		    ],
		    "people": [
		      {
		        "id": "peizhao", "name": "裴照", "present": true, "aliases": ["裴驿丞"],
		        "fields": [
		          {"id": "trust", "label": "信任", "kind": "number", "number": 30,
		           "min": 0, "max": 100, "pin": true},
		          {"id": "mood", "label": "神色", "kind": "enum", "option": "如常",
		           "options": ["如常", "戒备", "疲惫"]},
		          {"id": "secret", "label": "隐情", "kind": "text",
		           "text": "缺页不是他撕的，但他知道是谁。", "hidden": true},
		          {"id": "talked", "label": "已问过", "kind": "boolean", "flag": false},
		          {"id": "clues", "label": "线索", "kind": "list", "items": ["缺页", "封路"]}
		        ]
		      },
		      {
		        "id": "courier", "name": "送信人", "present": false,
		        "fields": [
		          {"id": "where", "label": "去向", "kind": "text", "text": "关外"}
		        ]
		      }
		    ],
		    "pins": ["scene.time", "scene.tension", "people.peizhao.trust"]
		  }
		}
	""".trimIndent()

	private val OPENING_CARD = """
		{
		  "name": "山月",
		  "description": "破庙里守夜的女子，自称是路过的香客。",
		  "personality": "温和，话里总留半句；不主动问，但记得你说过的每个细节。",
		  "scenario": "暴雨封山，你在一座荒庙里避雨，她已经在火堆旁坐了很久。",
		  "greeting": "火是我生的。你身上有血腥味——先烤火，等雨小了再说。"
		}
	""".trimIndent()

	private val OPENING_SCENE = """
		{
		  "world": "山中荒庙，暴雨封路，庙里只有一盏油灯和一堆火。",
		  "premise": "你带着伤闯进庙里，守夜的女子没有问你的来处，只让你坐下。",
		  "userPersona": "在山上遇袭、与同伴失散的旅人。",
		  "format": "第二人称，现在时，短段落；气氛安静，对话轻但锋利。",
		  "notes": "不要急着揭穿她的身份；她的问题比回答多。",
		  "stage": {
		    "mood": "moss",
		    "presentation": "novel",
		    "ornament": "wave",
		    "accent": "jade",
		    "typeface": "serif",
		    "ground": "canopy",
		    "texture": "linen",
		    "sheet": "edge",
		    "density": "airy",
		    "paragraph": "indent",
		    "speech": "rail",
		    "margin": "generous",
		    "header": "editorial",
		    "title": "quiet",
		    "panelPlacement": "footer",
		    "footer": "none",
		    "kicker": "山中 · 雨夜"
		  },
		  "state": {
		    "scene": [
		      {"id": "time", "label": "时辰", "kind": "text", "text": "雨夜", "pin": true},
		      {"id": "road", "label": "来路", "kind": "enum", "option": "山南",
		       "options": ["山南", "山北", "关外"]},
		      {"id": "trusted", "label": "已托付", "kind": "boolean", "flag": false}
		    ],
		    "people": [
		      {"id": "shanyue", "name": "山月", "present": true, "fields": [
		        {"id": "trust", "label": "信任", "kind": "number", "number": 10,
		         "min": 0, "max": 100, "pin": true}
		      ]}
		    ],
		    "pins": ["scene.time", "people.shanyue.trust"]
		  },
		  "opening": {
		    "intro": "火堆烧起来了。在坐下之前，有三件小事要你想清楚。",
		    "fields": [
		      {"id": "name", "label": "名字", "kind": "text", "required": true,
		       "target": "userPersona", "default": ""},
		      {"id": "wound", "label": "伤在哪", "kind": "choice",
		       "options": ["肩上", "肋下", "小臂"], "required": true,
		       "target": "userPersona"},
		      {"id": "road", "label": "从哪上山", "kind": "choice",
		       "options": ["山南", "山北", "关外"], "target": "scene.road"},
		      {"id": "told", "label": "告诉她吗", "kind": "boolean",
		       "target": "scene.trusted"}
		    ]
		  }
		}
	""".trimIndent()

	private val IMMERSIVE_CARD = """
		{
		  "name": "零",
		  "description": "只在雨里出现的联络人，收费是一段记忆。",
		  "personality": "说话像念广告词，从不正面回答问题。",
		  "scenario": "霓虹城下了一整夜的雨，广告牌的倒影里多了一个人。",
		  "greeting": "雨还下着，你就还有三分钟。说吧，拿什么换？"
		}
	""".trimIndent()

	private val IMMERSIVE_SCENE = """
		{
		  "world": "霓虹城，雨夜，天台下面是永远不熄的广告屏和看不清的人流。",
		  "premise": "你在天台等一个只存在于广告牌倒影里的联络人，雨把他一点点描出来。",
		  "userPersona": "丢了三天记忆的跑者。",
		  "format": "第二人称，现在时，短段；画面感强，少解释设定。",
		  "notes": "让雨、光和倒影承担叙事；三分钟内不要让他说出全名。",
		  "stage": {
		    "mood": "synth",
		    "presentation": "novel",
		    "ornament": "star",
		    "accent": "violet",
		    "typeface": "sans",
		    "ground": "canopy",
		    "texture": "grid",
		    "sheet": "panel",
		    "density": "airy",
		    "paragraph": "flush",
		    "speech": "auto",
		    "margin": "regular",
		    "header": "bare",
		    "title": "display",
		    "panelPlacement": "footer",
		    "footer": "none",
		    "kicker": "霓虹城 · 雨夜 · 天台",
		    "immersive": true
		  }
		}
	""".trimIndent()

	private val RICH_CARD = """
		{
		  "name": "迟野",
		  "description": "旧城区修表匠，左手比右手稳，替人修表也替人改时间。",
		  "personality": "耐心，寡言，讲起齿轮就停不下来；对迟到的人格外宽容。",
		  "scenario": "梅雨季，一只停在四点十七分的手表被送进店里。",
		  "greeting": "表停了？先坐。四点十七分——这时间有点眼熟。",
		  "exampleDialogue": "迟野：这表的发条是新换的。\n客人：我没换过。\n迟野：那换它的人，也想让它停在这儿。",
		  "boundaries": "不描写暴力和尸体细节；玩家的角色可以随时离开。",
		  "authorNote": "第二人称；对话短，留白多；时间、齿轮、雨是常用意象。",
		  "temperature": 0.9,
		  "topP": 0.95,
		  "maxTokens": 1200
		}
	""".trimIndent()

	private val RICH_SCENE = """
		{
		  "world": "梅雨不断的旧城区，修表铺在巷子最里面，橱窗里挂满了停摆的钟。",
		  "premise": "你送来一只停在四点十七分的手表，修表匠认出了这个时间。",
		  "userPersona": "替去世的亲人整理遗物的年轻人。",
		  "format": "第二人称，现在时，段落短；对话少，多用停顿和物件推进。",
		  "notes": "迟野知道表的主人是谁，但不会一次说完；让玩家自己问。",
		  "stage": {
		    "mood": "noir",
		    "presentation": "novel",
		    "ornament": "square",
		    "accent": "auto",
		    "typeface": "serif",
		    "ground": "plain",
		    "texture": "none",
		    "sheet": "edge",
		    "density": "balanced",
		    "paragraph": "flush",
		    "speech": "plain",
		    "margin": "regular",
		    "header": "editorial",
		    "title": "quiet",
		    "panelPlacement": "footer",
		    "footer": "none",
		    "kicker": "旧城区 · 梅雨 · 修表铺"
		  }
		}
	""".trimIndent()

	private val LETTER_CARD = """
		{
		  "name": "周嬷嬷",
		  "description": "旧宅里最后一位老佣人，识字不多，但记得每一封信。",
		  "personality": "慢，谨慎，说到旧事会先停一停；对主人家的事守口如瓶到近乎固执。",
		  "scenario": "旧宅要卖了，你回来整理遗物，她守着一箱信和一炉火。",
		  "greeting": "箱子在阁楼。钥匙我没有——太太临走前说，等有人真心想读再开。"
		}
	""".trimIndent()

	private val LETTER_SCENE = """
		{
		  "world": "海边旧宅，主人去世三年，房子即将出售，雨从早上就没停过。",
		  "premise": "你回来整理遗物，阁楼里有一箱未寄出的信，老佣人知道钥匙在哪。",
		  "userPersona": "房主的远房晚辈，受委托来清点遗物。",
		  "format": "第二人称，现在时，段落短；像翻旧信一样慢，少用感叹句。",
		  "notes": "信的内容不要一次给全；周嬷嬷的沉默比她说的话多。",
		  "stage": {
		    "mood": "blood",
		    "presentation": "novel",
		    "ornament": "seal",
		    "accent": "auto",
		    "typeface": "serif",
		    "ground": "plain",
		    "texture": "ruled",
		    "sheet": "page",
		    "density": "balanced",
		    "paragraph": "flush",
		    "speech": "plain",
		    "margin": "generous",
		    "header": "plate",
		    "title": "quiet",
		    "panelPlacement": "footer",
		    "footer": "running",
		    "kicker": "海边旧宅 · 雨"
		  },
		  "front": {
		    "place": "海边旧宅 · 阁楼",
		    "time": "第三年的雨季",
		    "epigraph": "有些信不是寄不出去，是收信的人已经不在了。",
		    "attribution": "摘自未寄出的第七封"
		  }
		}
	""".trimIndent()
}

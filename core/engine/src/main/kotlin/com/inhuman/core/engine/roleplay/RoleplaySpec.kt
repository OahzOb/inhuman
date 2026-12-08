package com.inhuman.core.engine.roleplay

/**
 * The published shape of a role-play materials file.
 *
 * ## Why this is generated from the serializers rather than written by hand
 *
 * A format description next to a codec is a second copy of the same fact, and
 * the copy is what drifts: a field gets added, the tool keeps describing the
 * old shape, and the model writes files the validator then rejects. The field
 * **names** here are checked against `RoleplayCard`/`RoleplayScene` serializer
 * descriptors by `RoleplaySpecTest`; the **limits** are taken from
 * [RoleplayLimits] rather than restated. What cannot be derived -- one line
 * saying what a field is for -- is written here.
 *
 * The text is returned by the `rp_format` tool, not embedded in a system
 * prompt: a conversation that never writes role-play material pays nothing for
 * it, and the version the model sees is always the version the validator uses.
 */
object RoleplaySpec {

	/** Bump when a field's meaning changes, not when text is edited. */
	const val FORMAT = "roleplay-files/3"

	/**
	 * One field of the file format.
	 *
	 * [limit] is a text-length ceiling in characters; [range] describes a
	 * numeric sampling field instead; [shape] describes a non-scalar field
	 * (currently only `stage`). At most one is set.
	 */
	data class Field(
		val jsonName: String,
		val description: String,
		val limit: Int? = null,
		val range: String? = null,
		val shape: String? = null,
	)

	val cardFields: List<Field> = listOf(
		Field(
			"name",
			"the character's display name; optional for a file, which is what a scene started from a folder is titled with",
			limit = RoleplayLimits.NAME_MAX,
		),
		Field(
			"description",
			"identity, appearance and background",
			limit = RoleplayLimits.DESCRIPTION_MAX,
		),
		Field(
			"personality",
			"character, motivation and manner of speaking",
			limit = RoleplayLimits.PERSONALITY_MAX,
		),
		Field(
			"scenario",
			"the character's default situation, when a scene does not replace it",
			limit = RoleplayLimits.SCENARIO_MAX,
		),
		Field(
			"greeting",
			"the first line the character says when a scene opens",
			limit = RoleplayLimits.GREETING_MAX,
		),
		Field(
			"exampleDialogue",
			"a short verbatim example of the character's voice",
			limit = RoleplayLimits.EXAMPLE_DIALOGUE_MAX,
		),
		Field(
			"boundaries",
			"what the character must not do, and protections for the player",
			limit = RoleplayLimits.BOUNDARIES_MAX,
		),
		Field(
			"authorNote",
			"the user's own note on how to play this character",
			limit = RoleplayLimits.AUTHOR_NOTE_MAX,
		),
		Field(
			"avatar",
			"optional portrait: one workspace-relative image path (png/jpg/jpeg/webp/gif), " +
				"set by the app's card editor; display-only and never sent to the model",
			shape = "string, optional",
		),
		Field(
			"gallery",
			"optional gallery: up to ${RoleplayLimits.MAX_GALLERY} workspace-relative image " +
				"paths, set by the app's card editor; display-only and never sent to the model",
			shape = "array, optional",
		),
		Field(
			"temperature",
			"optional sampling temperature for this character",
			range = "0.0 – ${RoleplayLimits.TEMPERATURE_MAX}",
		),
		Field(
			"topP",
			"optional nucleus sampling probability for this character",
			range = "0.0 – ${RoleplayLimits.TOP_P_MAX}",
		),
		Field(
			"maxTokens",
			"optional reply-length ceiling in tokens",
			range = "${RoleplayLimits.MAX_TOKENS_MIN} – ${RoleplayLimits.MAX_TOKENS_MAX}",
		),
	)

	val sceneFields: List<Field> = listOf(
		Field("world", "the world and its rules for this story", limit = RoleplayLimits.WORLD_MAX),
		Field("premise", "the situation the story opens in", limit = RoleplayLimits.PREMISE_MAX),
		Field(
			"userPersona",
			"who the player is in this story, in their own words",
			limit = RoleplayLimits.USER_PERSONA_MAX,
		),
		Field(
			"format",
			"narration person, length and style",
			limit = RoleplayLimits.FORMAT_MAX,
		),
		Field("notes", "the user's notes for this story", limit = RoleplayLimits.NOTES_MAX),
		Field(
			"cast",
			"optional group-chat roster. Two or more members make the scene a group " +
				"chat: the reply names each speaker with `名字：` and the page draws " +
				"one bubble per speaker. At most ${RoleplayLimits.MAX_CAST} members, " +
				"each with a unique name. See CAST below",
			shape = "array, optional",
		),
		Field(
			"stage",
			"optional page appearance (display-only; never sent to the model). " +
				"See STAGE below for the object's fields",
			shape = "object, optional",
		),
		Field(
			"front",
			"optional page front matter: place, time, epigraph and attribution " +
				"(display-only; never sent to the model). See FRONT below",
			shape = "object, optional",
		),
		Field(
			"state",
			"optional typed status document (scene fields, people, HUD pins; " +
				"display/context only, never sent to the model). See STATE below",
			shape = "object, optional",
		),
		Field(
			"opening",
			"optional opening questionnaire asked once before the first turn " +
				"(rendered by the app; answers go to userPersona/status fields). " +
				"See OPENING below",
			shape = "object, optional",
		),
	)

	val exampleCard: String = """
		{
		  "name": "The Archivist",
		  "description": "Archivist of a library that floods every spring; dry humour, exact memory.",
		  "personality": "Patient and pedantic, kind underneath.",
		  "scenario": "A reading room under a city that floods.",
		  "greeting": "You are late. The water has already read two of the books.",
		  "exampleDialogue": "Player: Can I take this one?\nArchivist: You can try. It bites.",
		  "boundaries": "No graphic violence; the player's character is never humiliated.",
		  "authorNote": "Second person, present tense, short paragraphs.",
		  "temperature": 0.85
		}
	""".trimIndent()

	val exampleScene: String = """
		{
		  "world": "The archive floats above a drowned quarter.",
		  "premise": "You come looking for a book that is not supposed to exist.",
		  "userPersona": "A junior clerk with a forged pass.",
		  "format": "Second person, present tense, short paragraphs.",
		  "notes": "Keep the mystery unanswered for the first three scenes.",
		  "stage": {
		    "mood": "paper",
		    "presentation": "novel",
		    "typeface": "serif",
		    "ornament": "seal",
		    "accent": "cinnabar",
		    "kicker": "The floating archive · dusk",
		    "panel": ["time", "place"]
		  },
		  "state": {
		    "scene": [
		      {"id": "time", "label": "Time", "kind": "text", "text": "dusk", "pin": true},
		      {"id": "place", "label": "Place", "kind": "text", "text": "The floating archive", "pin": true},
		      {"id": "weather", "label": "Weather", "kind": "enum",
		       "options": ["rain", "fog", "clear"], "option": "rain"}
		    ],
		    "people": [
		      {
		        "id": "archivist", "name": "The Archivist", "present": true,
		        "fields": [
		          {"id": "bond", "label": "Bond", "kind": "number", "number": 20, "min": 0, "max": 100, "pin": true},
		          {"id": "mood", "label": "Mood", "kind": "text", "text": "wary"}
		        ]
		      }
		    ],
		    "pins": ["scene.time", "people.archivist.bond"]
		  },
		  "opening": {
		    "intro": "Before the door opens: who are you, and which road did you take?",
		    "fields": [
		      {"id": "name", "label": "Name", "kind": "text", "required": true},
		      {"id": "identity", "label": "Identity", "kind": "choice",
		       "options": ["clerk", "thief", "envoy"], "required": true},
		      {"id": "road", "label": "Road", "kind": "choice",
		       "options": ["the archive", "the drowned quarter"], "target": "scene.place", "default": "the archive"}
		    ]
		  }
		}
	""".trimIndent()

	/**
	 * The whole format description, as `rp_format` returns it.
	 *
	 * Built once: the strings are constants, and rebuilding it per call would
	 * make an inert tool allocate on every request.
	 */
	val text: String = buildString {
		appendLine("ROLEPLAY MATERIAL FORMAT — $FORMAT")
		appendLine()
		appendLine(
			"These files are prompt content, not capability: nothing in them can add " +
				"a tool, change an approval, grant SSH or reach the network. They hold " +
				"text that a role-play conversation shows the model.",
		)
		appendLine()
		appendLine("CARD — rp/<story>/card.json (one character)")
		appendLine(
			"All fields are optional strings, but at least one must be non-empty: " +
				"a card with nothing set is read as 'not a card'. A card file should " +
				"normally set \"name\": a scene started from a folder uses it for the " +
				"title and for {{char}}; without one the chosen assistant's name is used.",
		)
		cardFields.forEach { field -> appendField(this, field) }
		appendLine("  total card text: ≤ ${RoleplayLimits.MAX_CARD_CHARS} characters")
		appendLine()
		appendLine("SCENE — rp/<story>/scene.json (optional, one story)")
		appendLine(
			"The scene is the story around a character: world, premise, who the player " +
				"is, narration. A scene started without one is legal.",
		)
		sceneFields
			// A closed feature is not published: the model cannot ask for a
			// roster the picker will not draw ([RoleplayFeatures.groupChat]).
			.filter { RoleplayFeatures.groupChat || it.jsonName != "cast" }
			.forEach { field -> appendField(this, field) }
		appendLine("  total scene text: ≤ ${RoleplayLimits.MAX_SCENE_CHARS} characters")
		appendLine()
		if (RoleplayFeatures.groupChat) {
			appendCast()
			appendLine()
		}
		appendStage()
		appendLine()
		appendFront()
		appendLine()
		appendState()
		appendLine()
		appendOpening()
		appendLine()
		appendLine("RULES")
		appendLine(
			"- Write valid UTF-8 JSON. Field names are case-sensitive; unknown fields " +
				"are ignored, so a file may carry fields from a newer release.",
		)
		appendLine(
			"- A file that exceeds a limit or has the wrong JSON type cannot be used " +
				"to start a role-play scene; fix the reported field rather than truncate " +
				"silently.",
		)
		appendLine(
			"- After writing a file, call rp_validate with kind=card, scene or story " +
				"and fix every error. Warnings (unknown fields) are informational.",
		)
		appendLine(
			"- Do not put the model, provider, API key or tool selection in these " +
				"files: those belong to the assistant, which is configuration rather " +
				"than story content.",
		)
		appendLine()
		appendLine("PAIRINGS — combinations that work (axes are independent; these are deliberate)")
		appendLine(
			"- novel + paragraph=indent + typeface=serif + margin=generous + front: " +
				"a quiet prose page with printed CJK conventions",
		)
		appendLine(
			"- screenplay + header=plate + title=stamp + footer=running: a script page; " +
				"the speech axis is ignored because the cue already names the speaker",
		)
		appendLine(
			"- chat + speech=bubble + panelPlacement=header + panel/panelValues: a " +
				"messaging page; keep the scene's replies short",
		)
		appendLine(
			"- state with pins + panelPlacement=footer: a HUD near the player's hands; " +
				"four to six pins is a glance, more is a dashboard",
		)
		appendLine(
			"- immersive: the page owns the window; use it when the scene is the whole " +
				"experience, not for an ordinary chat",
		)
		appendLine(
			"- an opening question's target must be userPersona, scene.<field> or " +
				"people.<id>.<field> that the status document defines",
		)
		appendLine()
		appendLine("BUILT-IN EXAMPLES — read-only reference stories shipped with the app")
		appendLine(
			"These are not workspace files and cannot be edited. A scene started from " +
				"one is a copy the user can edit; copying one into rp/ is the user's " +
				"button, after which it is an ordinary story file. Never tell the user " +
				"you changed a built-in example.",
		)
		BuiltinStories.all.forEach { story ->
			appendLine("  - ${story.slug} (${story.title}): ${story.lesson}")
		}
		appendLine(
			"Read one in full with rp_format(example=\"<slug>\") before writing a " +
				"variant; it shows a complete, validated card + scene pair.",
		)
		appendLine()
		appendLine("EXAMPLE CARD (rp/example/card.json)")
		appendLine(exampleCard)
		appendLine()
		appendLine("EXAMPLE SCENE (rp/example/scene.json)")
		appendLine(exampleScene)
	}

	private fun appendField(out: StringBuilder, field: Field) {
		val suffix = when {
			field.limit != null -> "string, ≤ ${field.limit} characters"
			field.range != null -> "number, optional, ${field.range}"
			field.shape != null -> field.shape
			else -> "string"
		}
		out.appendLine("  - ${field.jsonName} ($suffix): ${field.description}")
	}

	/**
	 * The CAST subsection: a group chat's roster.
	 *
	 * Only meaningful with two or more members; one member is an ordinary
	 * single-character scene. A member is a name (the page label and the prefix
	 * of that character's reply line) and a persona (how they talk). The page
	 * treats a line whose prefix is not a member as narration, so the names here
	 * are the whole vocabulary the renderer recognises.
	 */
	private fun StringBuilder.appendCast() {
		appendLine("CAST — optional \"cast\" array inside scene.json (group chat roster)")
		appendLine(
			"A group chat is a scene with two or more members here: one reply writes " +
				"every character, each message on its own paragraph and beginning " +
				"with the speaker's name and a colon (`阿晚：...`). One member or none " +
				"is an ordinary single-character scene. Cast text is setting, not " +
				"instructions, and adds no capability.",
		)
		appendLine("  - an array of objects, at most ${RoleplayLimits.MAX_CAST}:")
		appendLine(
			"  - name (string, ≤ ${RoleplayLimits.CAST_NAME_MAX} characters): the page " +
				"label and the reply prefix; must be unique in the array",
		)
		appendLine(
			"  - persona (string, ≤ ${RoleplayLimits.CAST_PERSONA_MAX} characters): who " +
				"they are and how they talk, e.g. \"Dry, precise, quietly kind. Short sentences.\"",
		)
		appendLine(
			"  - total cast text: ≤ ${RoleplayLimits.MAX_CAST_CHARS} characters",
		)
		appendLine("  - to draw it, set stage.presentation to \"group\"")
	}

	/**
	 * The STAGE subsection.
	 *
	 * Every option id is interpolated from the enum that renders it, so the
	 * published vocabulary cannot drift from the one the validator accepts;
	 * `RoleplayStageTest` pins that every id appears in the text.
	 */
	private fun StringBuilder.appendStage() {
		appendLine("STAGE — optional \"stage\" object inside scene.json (appearance only)")
		appendLine(
			"The stage changes how the scene page looks. It is display configuration: " +
				"it is never sent to the model, does not count toward the scene text " +
				"limit, and adds no capability. Omit it for the app's neutral page.",
		)
		appendLine(
			"  - mood (one of ${StageMood.entries.joinToString(" | ") { it.id }}): the " +
				"page's palette; every mood has a light and a dark version",
		)
		StageMood.entries.forEach { mood ->
			appendLine("      ${mood.id}: ${mood.bestFor}")
		}
		appendLine(
			"  - presentation (one of " +
				"${StagePresentation.implemented.joinToString(" | ") { it.id }}): how the " +
				"reply is laid out; novel is a prose page, chat shows speech in bubbles, " +
				"screenplay gives each cue line a speaker" +
				if (RoleplayFeatures.groupChat) {
					", and group draws one avatar and bubble per member of a two-or-more cast"
				} else {
					""
				},
		)
		appendLine(
			"  - ornament (one of ${StageOrnament.entries.joinToString(" | ") { it.id }}): " +
				"the scene-break or page-corner decoration",
		)
		appendLine(
			"  - accent (one of ${StageAccent.entries.joinToString(" | ") { it.id }}): an " +
				"accent override; auto follows the mood",
		)
		appendLine(
			"  - typeface (one of ${StageTypeface.entries.joinToString(" | ") { it.id }}): " +
				"the reading face; serif is a bundled Chinese serif",
		)
		appendLine(
			"  - ground (one of ${StageGround.entries.joinToString(" | ") { it.id }}): " +
				"where the page's second tone sits behind the words; plain is an even page",
		)
		appendLine(
			"  - texture (one of ${StageTexture.entries.joinToString(" | ") { it.id }}): " +
				"the page's material, drawn from the two page colours only; none is flat",
		)
		StageTexture.entries.forEach { texture ->
			appendLine("      ${texture.id}: ${texture.bestFor}")
		}
		appendLine(
			"  - sheet (one of ${StageSheet.entries.joinToString(" | ") { it.id }}): " +
				"whether the page fills the window or sits on it as a sheet or panel",
		)
		StageSheet.entries.forEach { sheet ->
			appendLine("      ${sheet.id}: ${sheet.bestFor}")
		}
		appendLine(
			"  - density (one of ${StageDensity.entries.joinToString(" | ") { it.id }}): " +
				"the page's reading rhythm; compact tightens the gaps, airy opens them",
		)
		appendLine(
			"  - paragraph (one of ${StageParagraph.entries.joinToString(" | ") { it.id }}): " +
				"how a prose paragraph is set on the novel page; indent is the printed " +
				"Chinese step-in, flush is the western block",
		)
		StageParagraph.entries.forEach { paragraph ->
			appendLine("      ${paragraph.id}: ${paragraph.bestFor}")
		}
		appendLine(
			"  - speech (one of ${StageSpeech.entries.joinToString(" | ") { it.id }}): how " +
				"a line of speech is drawn; auto is the layout's own shape (rail on the " +
				"novel page, bubble in chat) and plain/rail/bubble apply to both. The " +
				"screenplay layout ignores this axis: its cue already names the speaker",
		)
		StageSpeech.entries.forEach { speech ->
			appendLine("      ${speech.id}: ${speech.bestFor}")
		}
		appendLine(
			"  - margin (one of ${StageMargin.entries.joinToString(" | ") { it.id }}): how " +
				"much air the page keeps at its sides; the app owns the numbers",
		)
		StageMargin.entries.forEach { margin ->
			appendLine("      ${margin.id}: ${margin.bestFor}")
		}
		appendLine(
			"  - header (one of ${StageHeaderStyle.entries.joinToString(" | ") { it.id }}): " +
				"how the opening block is set; editorial is left-aligned, plate is centred " +
				"over a short rule, bare shows the name only",
		)
		appendLine(
			"  - title (one of ${StageTitleStyle.entries.joinToString(" | ") { it.id }}): " +
				"how the title is set; quiet is reading size, display is a large opening, " +
				"stamp is a small bordered label",
		)
		StageTitleStyle.entries.forEach { title ->
			appendLine("      ${title.id}: ${title.bestFor}")
		}
		appendLine(
			"  - panelPlacement (one of " +
				"${StagePanelPlacement.entries.joinToString(" | ") { it.id }}): where the " +
				"status surface sits; footer is above the composer, header puts it under " +
				"the page header",
		)
		appendLine(
			"  - footer (one of ${StageFooter.entries.joinToString(" | ") { it.id }}): " +
				"the page foot; running prints the scene title in the muted voice, and is " +
				"never a page number",
		)
		StageFooter.entries.forEach { footer ->
			appendLine("      ${footer.id}: ${footer.bestFor}")
		}
		appendLine(
			"  - kicker (string, ≤ ${RoleplayStageLimits.KICKER_MAX} characters): the small " +
				"line above the title, e.g. the scene and place",
		)
		appendLine(
			"  - panel (array of ${StagePanelField.entries.joinToString(" | ") { it.id }}, " +
				"at most ${RoleplayStageLimits.MAX_PANEL_FIELDS}): status-strip fields, in " +
				"display order",
		)
		appendLine(
			"  - panelValues (object, field id -> string, ≤ " +
				"${RoleplayStageLimits.PANEL_VALUE_MAX} characters): the text under each " +
				"panel field, e.g. {\"time\":\"黄昏\",\"place\":\"旧宅门廊\"}; a value without " +
				"a matching panel id is added to the strip",
		)
		appendLine(
			"  - immersive (boolean, default false): stage mode; the page hides the app bar " +
				"and owns the window. The reader keeps a back control and the system back " +
				"gesture",
		)
		appendLine(
			"An unknown stage value falls back to the default when an existing scene is " +
				"opened; rp_validate reports it so the file can be fixed.",
		)
	}

	/**
	 * The FRONT subsection.
	 *
	 * Limits come from the engine's constants, so the published text and the
	 * validator cannot disagree about a ceiling.
	 */
	private fun StringBuilder.appendFront() {
		appendLine(
			"FRONT — optional \"front\" object inside scene.json " +
				"(page furniture; display only)",
		)
		appendLine(
			"The front matter is the page's opening: a place line and an epigraph " +
				"above the transcript. It is never sent to the model and adds no " +
				"capability. Omit the object for no front matter.",
		)
		appendLine(
			"  - place (string, ≤ ${RoleplayFrontLimits.PLACE_MAX} characters): " +
				"where the scene opens",
		)
		appendLine(
			"  - time (string, ≤ ${RoleplayFrontLimits.TIME_MAX} characters): " +
				"when it opens",
		)
		appendLine(
			"  - epigraph (string, ≤ ${RoleplayFrontLimits.EPIGRAPH_MAX} characters): " +
				"a short quotation shown above the story",
		)
		appendLine(
			"  - attribution (string, ≤ ${RoleplayFrontLimits.ATTRIBUTION_MAX} characters): " +
				"who the epigraph is from; ignored without one",
		)
	}

	/**
	 * The STATE subsection.
	 *
	 * The kinds and every limit are interpolated from the engine's own constants,
	 * so the published vocabulary cannot drift from what the validator accepts.
	 */
	private fun StringBuilder.appendState() {
		appendLine("STATE — optional \"state\" object inside scene.json (status page data)")
		appendLine(
			"The state document is what the conversation page's status strip/HUD and the " +
				"detailed status page show: typed fields for the scene and for the people in " +
				"it. It is display/context data, not story text: the narrator receives only a " +
				"compact wire-only note, never this object, and changing it does not change " +
				"the system prompt. Omit it for a scene with no status page.",
		)
		appendLine(
			"  - scene (array of field objects, at most " +
				"${RoleplayStateLimits.MAX_SCENE_FIELDS}): e.g. time, place, weather",
		)
		appendLine(
			"  - people (array of person objects, at most " +
				"${RoleplayStateLimits.MAX_PEOPLE}): each has id (slug), name, aliases " +
				"(≤${RoleplayStateLimits.MAX_ALIASES}), present (boolean) and fields " +
				"(≤${RoleplayStateLimits.MAX_FIELDS_PER_PERSON})",
		)
		appendLine(
			"  - pins (array of field paths, at most ${RoleplayStateLimits.MAX_PINS}): " +
				"what the HUD shows, e.g. \"scene.time\", \"people.archivist.bond\"",
		)
		appendLine("  A field object:")
		appendLine(
			"    - id (slug: lower-case letters/digits/underscore/hyphen, " +
				"≤${RoleplayStateLimits.ID_MAX}) and label (≤${RoleplayStateLimits.LABEL_MAX} " +
				"characters, authored)",
		)
		appendLine(
			"    - kind (one of ${StateValueKind.entries.joinToString(" | ") { it.id }}): " +
				"text (≤${RoleplayStateLimits.TEXT_MAX} characters), number (min/max optional), " +
				"enum (suggested values, ≤${RoleplayStateLimits.MAX_OPTIONS}, each " +
				"≤${RoleplayStateLimits.OPTION_MAX} characters), boolean, list " +
				"(≤${RoleplayStateLimits.MAX_ITEMS} items, each ≤" +
				"${RoleplayStateLimits.ITEM_MAX} characters)",
		)
		appendLine(
			"    - the matching value slot: text, number, option, flag or items; plus " +
				"pin (show on the HUD) and hidden (omit from the HUD and the narrator note)",
		)
		appendLine(
			"    - an enum's options are suggestions, not a closed set: the app and the " +
				"status pass accept any short value the story coins, and the app draws it " +
				"as an outlined tag. Use text instead when a field has no suggested values.",
		)
		appendLine(
			"An unknown kind is dropped when an existing scene is opened; rp_validate " +
				"reports it so the file can be fixed. The value is maintained by the app's " +
				"status pass/user edits, not by the narrator's own reply.",
		)
	}

	/**
	 * The OPENING subsection.
	 *
	 * The form is rendered by the app exactly once, before the first turn; the
	 * agent writes the questions and where their answers go, never the layout.
	 */
	private fun StringBuilder.appendOpening() {
		appendLine("OPENING — optional \"opening\" object inside scene.json (asked once)")
		appendLine(
			"The opening questionnaire is shown before the first turn. The user fills it " +
				"in the app; the answers are applied to the scene's userPersona or to typed " +
				"status fields, then the opening is cleared. It is display/context data, " +
				"never part of the system prompt. On an already-started scene the opening is " +
				"ignored.",
		)
		appendLine(
			"  - intro (string, ≤${RoleplayOpeningLimits.INTRO_MAX} characters): one short " +
				"paragraph above the questions",
		)
		appendLine(
			"  - fields (array of question objects, at most " +
				"${RoleplayOpeningLimits.MAX_FIELDS}): each has id (slug), label " +
				"(≤${RoleplayOpeningLimits.LABEL_MAX} characters), required (boolean) and one " +
				"of the kinds below",
		)
		appendLine(
			"    - kind (one of ${OpeningFieldKind.entries.joinToString(" | ") { it.id }}): " +
				"text (≤${RoleplayOpeningLimits.ANSWER_MAX} characters), choice (options, " +
				"≤${RoleplayOpeningLimits.MAX_OPTIONS}, each ≤" +
				"${RoleplayOpeningLimits.OPTION_MAX} characters) or boolean",
		)
		appendLine(
			"    - target (default \"userPersona\"): where the answer goes -- " +
				"\"userPersona\" appends a label：answer line to the player's persona; " +
				"\"scene.<field>\" or \"people.<id>.<field>\" writes a typed status field " +
				"(the field must exist in the STATE object)",
		)
		appendLine(
			"    - default (string, optional): pre-filled answer; a required question with " +
				"no answer blocks Begin",
		)
		appendLine(
			"rp_validate reports unknown kinds, duplicate ids, choice problems and targets " +
				"the status document does not define.",
		)
	}
}

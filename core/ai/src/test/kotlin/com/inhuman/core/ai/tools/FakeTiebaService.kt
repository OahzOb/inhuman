package com.inhuman.core.ai.tools

import com.inhuman.core.ai.tieba.TiebaApiException
import com.inhuman.core.ai.tieba.TiebaFloor
import com.inhuman.core.ai.tieba.TiebaForum
import com.inhuman.core.ai.tieba.TiebaReadService
import com.inhuman.core.ai.tieba.TiebaThread

/**
 * A configurable Tieba service for the tool tests: argument handling, caps and
 * result wording are what the tool layer owns, and none of that should need a
 * network.
 */
internal class FakeTiebaService : TiebaReadService {

	override var loggedIn: Boolean = false

	var forumResult: TiebaForum = TiebaForum(
		name = "原神",
		id = 1L,
		category = "游戏",
		slogan = "",
		members = 0L,
		threadCount = 0L,
		postCount = 0L,
		page = 1,
		totalPages = 1,
		totalThreads = 0L,
		threads = emptyList(),
	)

	var threadResult: TiebaThread = TiebaThread(
		tid = 1L,
		title = "t",
		forumName = "原神",
		floors = emptyList(),
		returnedPage = 1,
		totalPages = 1,
		totalFloors = 0L,
		loggedIn = false,
	)

	var failure: Exception? = null

	var lastForumName = ""
	var lastForumPage = 0
	var lastTid = 0L
	var lastThreadPage = 0
	var forumCalls = 0
	var threadCalls = 0

	override suspend fun forum(name: String, page: Int): TiebaForum {
		forumCalls++
		lastForumName = name
		lastForumPage = page
		failure?.let { throw it }
		return forumResult
	}

	override suspend fun thread(tid: Long, page: Int): TiebaThread {
		threadCalls++
		lastTid = tid
		lastThreadPage = page
		failure?.let { throw it }
		if (page > 1 && !loggedIn) {
			throw TiebaApiException(
				TiebaApiException.NEEDS_LOGIN,
				"page $page of thread $tid",
			)
		}
		return threadResult
	}
}

internal fun tiebaThreadOf(
	tid: Long = 7L,
	title: String = "璃月加强来了",
	forumName: String = "原神",
	returnedPage: Int = 1,
	totalPages: Int = 2,
	totalFloors: Long = 60L,
	loggedIn: Boolean = false,
	floors: List<TiebaFloor> = listOf(
		TiebaFloor(
			floor = 1,
			postId = 1L,
			author = "阿伟",
			time = "11-26 17:19",
			content = "如何评价？",
			isThreadAuthor = true,
		),
	),
): TiebaThread = TiebaThread(
	tid = tid,
	title = title,
	forumName = forumName,
	floors = floors,
	returnedPage = returnedPage,
	totalPages = totalPages,
	totalFloors = totalFloors,
	loggedIn = loggedIn,
)

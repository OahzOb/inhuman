package com.inhuman.web

import com.inhuman.core.ai.tieba.TiebaClient
import com.inhuman.core.ai.tieba.TiebaCredentials
import com.inhuman.core.ai.tieba.TiebaReadService

/**
 * The one anonymous-or-linked Tieba client for the process.
 *
 * ## Why one instance
 *
 * The client paces its requests (Baidu's risk control watches bursts) and keeps
 * that pacing state; a second instance per conversation would start its own
 * counter and double the request rate. Sharing it shares no account data: the
 * credentials are read from a supplier on every request, so whichever
 * conversation asks gets the current setting and unlinking takes effect
 * immediately.
 *
 * The supplier is installed at the same wiring point that creates a
 * `ChatViewModel`; there is exactly one app-wide store behind it.
 */
object TiebaReadProvider {

	private var credentials: () -> TiebaCredentials? = { null }

	private val client: TiebaReadService by lazy {
		TiebaClient(credentials = { credentials() })
	}

	fun service(source: () -> TiebaCredentials?): TiebaReadService {
		credentials = source
		return client
	}
}

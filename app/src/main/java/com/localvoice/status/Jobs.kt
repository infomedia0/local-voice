package com.localvoice.status

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** App-lifetime scope for user-started jobs (e.g. test-file import) so hiding/leaving a screen never cancels them. */
object Jobs { val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default) }

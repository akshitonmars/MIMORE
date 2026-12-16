package com.mimore.app.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService

class MimoreVoiceInteractionSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession {
        return MimoreVoiceInteractionSession(this)
    }
}

class MimoreVoiceInteractionSession(
    context: Context,
) : VoiceInteractionSession(context) {

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        val assistIntent = Intent(context, MimoreAssistActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP,
            )
            putExtra(MimoreAssistActivity.EXTRA_TRIGGER_SOURCE, MimoreAssistActivity.TRIGGER_SYSTEM_ASSIST)
        }
        runCatching {
            context.startActivity(assistIntent)
        }
        // Close the empty system session shell so MimoreAssistActivity owns touches & lock-screen handoff cleanly.
        finish()
    }
}

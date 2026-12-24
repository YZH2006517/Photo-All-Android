package org.photoall.film.collage

import android.content.Context
import android.content.Intent
import android.net.Uri
import studio.photoall.platform.Workspace

/** The shared editor returns the new image URI to the previous composition. */
object Flows {
    fun edit(context: Context, uri: Uri): Intent =
        Workspace.intent(context, "grain", uri, null, uri.authority == context.packageName + ".files")
}

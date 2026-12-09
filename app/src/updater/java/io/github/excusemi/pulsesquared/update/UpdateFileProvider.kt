package io.github.excusemi.pulsesquared.update

import androidx.core.content.FileProvider
import io.github.excusemi.pulsesquared.R

/** Hands a downloaded update to the system installer (res/xml/update_paths.xml: the updates folder only). */
class UpdateFileProvider : FileProvider(R.xml.update_paths)

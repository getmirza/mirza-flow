package app.getmirza.qalam

import app.getmirza.keyboard.full.MirzaFullKeyboardService

/**
 * The Mirza keyboard under the voice keyboard's class name: one app (owner, 27 Nov) installed over the voice keyboard
 * keeps the same keyboard id (app.getmirza.keyboard/app.getmirza.qalam.FlowKeyboardService), so Android keeps it
 * enabled and selected after the update. The manifest declares only this one.
 */
class FlowKeyboardService : MirzaFullKeyboardService()

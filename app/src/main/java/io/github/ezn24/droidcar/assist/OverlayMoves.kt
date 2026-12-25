package io.github.ezn24.droidcar.assist

/**
 * Remembers the last assistant task moved to the car, so a move that failed or was refused is not repeated on every poll.
 *
 * It lasts for one request only. Gemini reuses its task while the old window is still open: opened by the voice key at
 * 11:49:26 and left on the car's hidden display, the same activity came back on the phone for "OK Google" at 11:50:10,
 * and the memory of the first move kept it there (S24 + ChairPlay, 2026-12-24).
 */
internal class OverlayMoves {
    var task = -1
        private set
    private var target = -1

    /** True when [task] may be moved to [target] now; remembers it. */
    fun claim(
        task: Int,
        target: Int,
    ): Boolean {
        if (task < 0 || (task == this.task && target == this.target)) return false
        this.task = task
        this.target = target
        return true
    }

    /**
     * The assistant was called again (hotword or voice key). [shownOnCar]: native mode still shows it on the car, where a
     * return to the phone means the user closed it, so that memory has to stay.
     */
    fun newRequest(shownOnCar: Boolean) {
        if (!shownOnCar) forget()
    }

    fun forget() {
        task = -1
        target = -1
    }
}

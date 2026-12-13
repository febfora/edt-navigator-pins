package local.edt.navigator.pin;

// All calls run on the SWT thread. EDT replaces the viewer filters whenever its own
// filters change, so the user's choice must survive removal of our ViewerFilter.
abstract class NavigationMode {
    private boolean pinned;
    private boolean searching;
    private int revision;
    private Runnable pending;

    abstract boolean disposed();
    abstract boolean hasQuery();
    abstract boolean searchActive();
    abstract boolean subsystemActive();
    abstract boolean busy();
    abstract void later(int delay, Runnable task);
    abstract void displayPins(boolean show);
    abstract void clearSearch();
    abstract void resetStaleSearch();
    abstract void resetSubsystems();
    abstract void reportFailure();

    void searchChanged() {
        boolean query = hasQuery();
        if (query == searching) {
            return;
        }
        searching = query;
        if (query) {
            ++revision;
            pending = null;
            displayPins(false);
        } else {
            // EDT debounces input for 500 ms and schedules the search job after 100 ms.
            schedule(750);
        }
    }

    void filtersChanged() {
        if (disposed() || hasQuery()) {
            return;
        }
        if (searchActive() || subsystemActive()) {
            displayPins(false);
        }
        if (pending == null) {
            schedule(searchActive() ? 750 : 0);
        }
    }

    void navigate(Runnable action) {
        pending = action;
        if (hasQuery()) {
            clearSearch();
            searching = false;
            schedule(750);
        } else {
            settle(++revision, 0);
        }
    }

    void showPinned() {
        pinned = true;
        displayPins(true);
    }

    void showAll() {
        pinned = false;
        // Cancel navigation but let the scheduled search cleanup finish.
        pending = null;
        displayPins(false);
    }

    private void schedule(int delay) {
        int id = ++revision;
        later(delay, () -> settle(id, 0));
    }

    private void settle(int id, int attempt) {
        if (id != revision || disposed() || hasQuery()) {
            return;
        }
        if (busy()) {
            if (attempt < 100) {
                later(100, () -> settle(id, attempt + 1));
                return;
            }
            // Only explicit navigation expires. Enabling the tree may emit no filter event.
            boolean timedOut = pending != null;
            pending = null;
            if (pinned || searchActive()) {
                later(500, () -> settle(id, attempt));
            }
            if (timedOut) {
                reportFailure();
            }
            return;
        }
        if (searchActive()) {
            if (attempt < 20) {
                later(100, () -> settle(id, attempt + 1));
                return;
            }
            resetStaleSearch();
        }
        Runnable action = pending;
        pending = null;
        if (busy() || searchActive()) {
            if (action != null) {
                reportFailure();
            }
            return;
        }
        if (action != null && subsystemActive()) {
            resetSubsystems();
        }
        if (subsystemActive()) {
            displayPins(false);
            if (action != null) {
                reportFailure();
            }
            return;
        }
        displayPins(pinned);
        if (action != null) {
            action.run();
        }
    }
}

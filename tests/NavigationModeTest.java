package local.edt.navigator.pin;

import java.util.ArrayDeque;

// Simulate EDT replacing the viewer filters and completing search jobs out of order.
public final class NavigationModeTest extends NavigationMode {
    private final ArrayDeque<Runnable> tasks = new ArrayDeque<>();
    private boolean query, search, subsystem, disabled, visible, closed;
    private int failures, resets, opens;

    @Override boolean disposed() { return closed; }
    @Override boolean hasQuery() { return query; }
    @Override boolean searchActive() { return search; }
    @Override boolean subsystemActive() { return subsystem; }
    @Override boolean busy() { return disabled; }
    @Override void later(int delay, Runnable task) { tasks.add(task); }
    @Override void displayPins(boolean show) { visible = show; }
    @Override void clearSearch() { type(false); }
    @Override void resetStaleSearch() { resets++; search = false; }
    @Override void resetSubsystems() { subsystem = false; }
    @Override void reportFailure() { failures++; }

    private void type(boolean value) {
        query = value;
        searchChanged();
    }

    private void edt(boolean searching, boolean filtering) {
        visible = false;
        search = searching;
        subsystem = filtering;
        filtersChanged();
    }

    private void drain() {
        int remaining = 500;
        while (!tasks.isEmpty()) {
            if (--remaining < 0) {
                throw new AssertionError("Navigation did not settle");
            }
            tasks.remove().run();
        }
    }

    private void waitPastTimeout() {
        for (int i = 0; i < 110 && !tasks.isEmpty(); i++) {
            tasks.remove().run();
        }
    }

    private void slowSearch() {
        showPinned();
        type(true);
        edt(true, false);
        type(false);
        disabled = true;
        edt(false, false);
        waitPastTimeout();
        assert !visible && failures == 0;
        disabled = false;
        drain();
        assert visible : "Restore pins when the tree becomes enabled without another filter event";
    }

    private void removeLastPin() {
        showPinned();
        type(true);
        edt(true, false);
        type(false);
        showAll();
        drain();
        assert !search && resets == 1 && !visible : "Removing the last pin must preserve search cleanup";
    }

    public static void main(String[] args) {
        new NavigationModeTest().slowSearch();
        new NavigationModeTest().removeLastPin();
        var m = new NavigationModeTest();
        m.navigate(m::showPinned);
        assert m.visible;
        m.type(true);
        assert !m.visible;
        m.edt(true, false);
        m.type(false);
        m.edt(false, false);
        m.drain();
        assert m.visible && m.resets == 0;

        // The text was cleared, but EDT kept its filter.
        m.type(true);
        m.edt(true, false);
        m.type(false);
        m.drain();
        assert m.visible && !m.search && m.resets == 1;

        m.edt(false, true);
        m.drain();
        assert !m.visible && m.subsystem;
        m.type(true);
        m.edt(true, true);
        m.type(false);
        m.edt(false, true);
        m.drain();
        assert !m.visible && m.subsystem;
        m.edt(false, false);
        m.drain();
        assert m.visible;

        m.type(true);
        m.edt(true, true);
        m.navigate(() -> m.opens++);
        m.type(true);
        m.drain();
        assert m.query && m.search && m.subsystem && !m.visible && m.opens == 0;
        m.navigate(() -> m.opens++);
        m.drain();
        assert m.visible && !m.query && !m.search && !m.subsystem && m.opens == 1;

        m.showAll();
        m.type(true);
        m.type(false);
        m.drain();
        assert !m.visible;
        m.edt(true, false);
        m.disabled = true;
        m.navigate(m::showPinned);
        m.waitPastTimeout();
        assert !m.visible && m.search && m.failures == 1;
        m.disabled = false;
        m.drain();
        assert !m.visible && !m.search && m.failures == 1;
        m.navigate(m::showPinned);
        m.drain();
        assert m.visible && !m.search && m.failures == 1;

        m.type(true);
        m.type(false);
        m.showAll();
        m.drain();
        assert !m.visible;
        m.edt(true, false);
        m.closed = true;
        m.drain();
        assert m.search && !m.visible;
        System.out.println("NavigationMode tests passed");
    }
}

package local.edt.navigator.pin;

import java.util.List;

import org.eclipse.jface.action.Action;
import org.eclipse.jface.action.ActionContributionItem;
import org.eclipse.jface.action.IContributionItem;
import org.eclipse.ui.PlatformUI;
import org.eclipse.ui.actions.CompoundContributionItem;

public final class PinContextMenu extends CompoundContributionItem {
    @Override
    protected IContributionItem[] getContributionItems() {
        NavigatorPins navigator = NavigatorPins.find(PlatformUI.getWorkbench().getActiveWorkbenchWindow());
        if (navigator == null) {
            return new IContributionItem[0];
        }
        List<PinStore.Pin> selected = navigator.selectedPins();
        if (selected.isEmpty()) {
            return new IContributionItem[0];
        }
        boolean add = navigator.pins.shouldPin(selected);
        Action action = new Action(add ? "Закрепить" : "Открепить") {
            @Override
            public void run() {
                navigator.change(selected, add);
            }
        };
        return new IContributionItem[] { new ActionContributionItem(action) };
    }
}

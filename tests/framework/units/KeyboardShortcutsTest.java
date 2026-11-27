import android.view.KeyEvent;
import android.view.KeyboardShortcutGroup;
import android.view.KeyboardShortcutInfo;
import droiduin.app.KeyboardShortcuts;
import java.util.List;

/** The keyboard shortcuts helper's text: group labels, then each shortcut's keys and label. */
public class KeyboardShortcutsTest {
    public static void main(String[] args) {
        KeyboardShortcutGroup files = new KeyboardShortcutGroup("Files");
        files.addItem(new KeyboardShortcutInfo("New folder", 'n',
                KeyEvent.META_CTRL_ON | KeyEvent.META_SHIFT_ON));
        files.addItem(new KeyboardShortcutInfo("Next page", KeyEvent.KEYCODE_PAGE_DOWN, 0));
        KeyboardShortcutGroup unnamed = new KeyboardShortcutGroup(null);
        unnamed.addItem(new KeyboardShortcutInfo("Back", KeyEvent.KEYCODE_ESCAPE,
                KeyEvent.META_ALT_ON));
        String text = KeyboardShortcuts.text(List.of(files, unnamed)).toString();
        String want = "Files\nCtrl+Shift+N    New folder\nPage down    Next page\nAlt+Escape    Back";
        assert text.equals(want) : text;
        String none = KeyboardShortcuts.text(List.of()).toString();
        assert none.equals("This app has no keyboard shortcuts.") : none;
        System.out.println("KeyboardShortcutsTest ok");
    }
}

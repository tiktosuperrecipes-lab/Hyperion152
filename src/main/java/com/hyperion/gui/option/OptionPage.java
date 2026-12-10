package com.hyperion.gui.option;

import java.util.ArrayList;
import java.util.List;

/** Aba do menu: sequencia de titulos de grupo (String) e opcoes. */
public final class OptionPage {

    public final String title;
    private final List<Object> entries = new ArrayList<Object>();

    public OptionPage(String title) {
        this.title = title;
    }

    public OptionPage group(String name) {
        entries.add(name);
        return this;
    }

    public OptionPage add(Option o) {
        entries.add(o);
        return this;
    }

    public List<Object> entries() {
        return entries;
    }

    public boolean isDirty() {
        for (int i = 0; i < entries.size(); i++) {
            Object e = entries.get(i);
            if (e instanceof Option && ((Option) e).isDirty()) return true;
        }
        return false;
    }
}

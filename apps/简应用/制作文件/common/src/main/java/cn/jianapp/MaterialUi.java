// SPDX-License-Identifier: Apache-2.0
package cn.jianapp;

import android.content.Context;
import android.text.TextUtils;
import android.view.ContextThemeWrapper;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;

import cn.jianapp.common.R;

/**
 * Material Views for the host's light Expressive theme. A participating activity can set
 * {@code R.style.Theme_JianHostMaterial} before {@code super.onCreate}. To theme only selected
 * controls, pass a {@link ContextThemeWrapper} with that style to these factories instead.
 * Neither option requires changing the application theme.
 */
public final class MaterialUi {
    private MaterialUi() {}

    public static MaterialButton iconAction(Context context, int iconRes,
                                            CharSequence description, Runnable action) {
        if (iconRes == 0 || TextUtils.isEmpty(description) || action == null) {
            throw new IllegalArgumentException("An icon, accessible name, and action are required");
        }
        MaterialButton button = new MaterialButton(new ContextThemeWrapper(
                context, R.style.ThemeOverlay_JianHostMaterial_IconAction));
        button.setIconResource(iconRes);
        button.setContentDescription(description);
        button.setTooltipText(description);
        button.setOnClickListener(view -> action.run());
        return button;
    }

    public static MaterialButton groupRow(Context context, int iconRes,
                                          CharSequence label, Runnable action) {
        if (TextUtils.isEmpty(label) || action == null) {
            throw new IllegalArgumentException("A row label and action are required");
        }
        MaterialButton row = new MaterialButton(new ContextThemeWrapper(
                context, R.style.ThemeOverlay_JianHostMaterial_GroupRow));
        row.setText(label);
        if (iconRes != 0) row.setIconResource(iconRes);
        row.setOnClickListener(view -> action.run());
        return row;
    }

    /** Add one vertical content container with full-width rows. */
    public static MaterialCardView groupCard(Context context) {
        MaterialCardView card = new MaterialCardView(new ContextThemeWrapper(
                context, R.style.ThemeOverlay_JianHostMaterial_GroupCard));
        card.setClipToOutline(true);
        return card;
    }
}

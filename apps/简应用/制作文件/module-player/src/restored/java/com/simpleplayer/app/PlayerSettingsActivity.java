package com.simpleplayer.app;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.materialswitch.MaterialSwitch;

import cn.jianapp.JianV3;
import cn.jianui.JianUi;

/** Independent video/music preferences, sharing the existing playback preference keys. */
public final class PlayerSettingsActivity extends Activity {
    private static final float[] SPEEDS = {0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f};
    private static final float[] HOLD_SPEEDS = {1.5f, 2f, 3f};
    private static final int[] JUMPS = {10, 20, 30, 60};
    private static final int[] REPEATS = {0, 1, 2};

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private TextView text(String value, int size, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setLineSpacing(dp(2), 1);
        return view;
    }

    private LinearLayout card() {
        return PlayerChrome.card(this);
    }

    private void add(LinearLayout parent, View view, int gap) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(gap);
        parent.addView(view, params);
    }

    private Spinner spinner(String label, String[] labels, int selected) {
        Spinner spinner = new Spinner(this);
        spinner.setAdapter(new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, labels));
        spinner.setSelection(selected);
        spinner.setMinimumHeight(dp(JianUi.TOUCH_TARGET));
        spinner.setContentDescription(label);
        spinner.setBackgroundTintList(JianUi.stateColors(JianV3.OUTLINE,JianV3.VIDEO_INK));
        return spinner;
    }

    private int nearestIndex(float[] values, float current) {
        int best = 0;
        for (int i = 1; i < values.length; i++) {
            if (Math.abs(values[i] - current) < Math.abs(values[best] - current)) best = i;
        }
        return best;
    }

    private int indexOf(int[] values, int current) {
        for (int i = 0; i < values.length; i++) if (values[i] == current) return i;
        return 0;
    }

    @Override public void onCreate(Bundle state) {
        setTheme(cn.jianapp.common.R.style.Theme_JianHostMaterial);
        super.onCreate(state);
        if (!cn.jianapp.ModuleDataStore.installed(this, "player")) { finish(); return; }
        LinearLayout content=PlayerChrome.page(this,"播放设置",this::finish);

        SharedPreferences video = PlaybackSettings.forMode(this, false);
        LinearLayout videoCard = card();
        add(videoCard, text("视频", 19, JianV3.VIDEO_INK), 0);
        MaterialSwitch videoBackground = backgroundSwitch(video.getBoolean("backgroundPlay", false));
        add(videoCard, videoBackground, 12);
        add(videoCard, text("默认倍速", 14, JianV3.TEXT), 12);
        Spinner speed = spinner("视频默认倍速", new String[]{"0.5×", "0.75×", "1×", "1.25×", "1.5×", "2×"},
                nearestIndex(SPEEDS, video.getFloat("normalSpeed", 1f)));
        add(videoCard, speed, 4);
        add(videoCard, text("长按倍速", 14, JianV3.TEXT), 12);
        Spinner hold = spinner("长按倍速", new String[]{"1.5×", "2×", "3×"},
                nearestIndex(HOLD_SPEEDS, video.getFloat("holdSpeed", 2f)));
        add(videoCard, hold, 4);
        add(videoCard, text("双击跳转", 14, JianV3.TEXT), 12);
        Spinner jump = spinner("双击跳转", new String[]{"10 秒", "20 秒", "30 秒", "60 秒"},
                indexOf(JUMPS, video.getInt("jumpSeconds", 10)));
        add(videoCard, jump, 4);
        add(content, videoCard, 10);

        SharedPreferences music = PlaybackSettings.forMode(this, true);
        LinearLayout musicCard = card();
        add(musicCard, text("音乐", 19, JianV3.VIDEO_INK), 0);
        MaterialSwitch musicBackground = backgroundSwitch(music.getBoolean("backgroundPlay", true));
        add(musicCard, musicBackground, 12);
        add(musicCard, text("默认倍速", 14, JianV3.TEXT), 12);
        Spinner musicSpeed = spinner("音乐默认倍速", new String[]{"0.5×", "0.75×", "1×", "1.25×", "1.5×", "2×"},
                nearestIndex(SPEEDS, music.getFloat("normalSpeed", 1f)));
        add(musicCard, musicSpeed, 4);
        add(musicCard, text("循环方式", 14, JianV3.TEXT), 12);
        Spinner repeat = spinner("音乐循环方式", new String[]{"不循环", "单曲循环", "列表循环"},
                Math.max(0, Math.min(2, music.getInt("repeatMode", 0))));
        add(musicCard, repeat, 4);
        add(content, musicCard, 14);

        MaterialButton save = new MaterialButton(this);
        save.setText("保存设置");
        save.setMinHeight(dp(JianUi.TOUCH_TARGET));
        save.setMinimumHeight(dp(JianUi.TOUCH_TARGET));
        PlayerChrome.styleButton(save, true);
        save.setOnClickListener(ignored -> {
            video.edit()
                    .putBoolean("backgroundPlay", videoBackground.isChecked())
                    .putFloat("normalSpeed", SPEEDS[speed.getSelectedItemPosition()])
                    .putFloat("holdSpeed", HOLD_SPEEDS[hold.getSelectedItemPosition()])
                    .putInt("jumpSeconds", JUMPS[jump.getSelectedItemPosition()])
                    .putBoolean("migrated", true)
                    .putBoolean("fitDefaultApplied", true)
                    .apply();
            music.edit()
                    .putBoolean("backgroundPlay", musicBackground.isChecked())
                    .putFloat("normalSpeed", SPEEDS[musicSpeed.getSelectedItemPosition()])
                    .putInt("repeatMode", REPEATS[repeat.getSelectedItemPosition()])
                    .putBoolean("migrated", true)
                    .apply();
            finish();
        });
        add(content, save, 20);
    }

    private MaterialSwitch backgroundSwitch(boolean checked) {
        MaterialSwitch control = new MaterialSwitch(this);
        control.setText("后台播放");
        control.setTextColor(JianV3.TEXT);
        control.setMinimumHeight(dp(JianUi.TOUCH_TARGET));
        control.setThumbTintList(PlayerChrome.checkedColors(JianV3.OUTLINE, JianV3.VIDEO_FILL, JianUi.DISABLED_TEXT));
        control.setTrackTintList(PlayerChrome.checkedColors(JianV3.GROUP, JianV3.VIDEO_INK, JianUi.DISABLED_BG));
        control.setThumbIconTintList(PlayerChrome.checkedColors(JianV3.SURFACE, JianV3.VIDEO_INK, JianUi.DISABLED_BG));
        control.setTrackDecorationTintList(PlayerChrome.checkedColors(JianV3.OUTLINE, android.graphics.Color.TRANSPARENT, JianUi.DISABLED_TEXT));
        control.setChecked(checked);
        return control;
    }
}

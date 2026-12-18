package dev.spellmeout.ime;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/** Android splits pointer events between keys. Each key owns its touch until release. */
final class KeyTouches implements View.OnTouchListener {
    private final Map<View, Contact> contacts = new HashMap<>();
    private final Handler timer = new Handler(Looper.getMainLooper());
    private final KeyPanel panel;
    private final Keyboard keyboard;
    private final float row, margin, dp;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Contact overlay;

    KeyTouches(KeyPanel panel, Keyboard keyboard, int keyHeight, int margin) {
        this.panel = panel;
        this.keyboard = keyboard;
        this.row = keyHeight;
        this.margin = margin;
        dp = panel.getResources().getDisplayMetrics().density;
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
    }

    @Override public boolean onTouch(View view, MotionEvent event) {
        Contact contact = contacts.get(view);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (contact != null) finish(contact, false);
                if (overlay != null) return true;
                contact = new Contact(view, event);
                if (!contacts.isEmpty()) {
                    // Independent thumb taps must not be joined into a gesture.
                    contact.glide = contact.canDrag = false;
                    for (Contact other : contacts.values()) other.glide = other.canDrag = false;
                }
                contacts.put(view, contact);
                timer.postDelayed(contact, 125);
                break;
            case MotionEvent.ACTION_MOVE:
            case MotionEvent.ACTION_UP:
                if (contact == null) break;
                for (int i = 0; i < event.getHistorySize(); i++) {
                    contact.move(event.getHistoricalX(i), event.getHistoricalY(i));
                }
                contact.move(event.getX(), event.getY());
                if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                    finish(contact, true);
                }
                break;
            case MotionEvent.ACTION_CANCEL:
                if (contact != null) finish(contact, false);
                break;
        }
        return true;
    }

    private void finish(Contact c, boolean release) {
        contacts.remove(c.key);
        timer.removeCallbacks(c);
        c.key.setPressed(false);
        if (overlay == c) {
            overlay = null;
            panel.invalidate();
        }
        if (c.dragging) keyboard.endDrag(release && !c.cancelled);
        else if (release) c.commit();
    }

    void cancel(View key) {
        Contact c = contacts.get(key);
        if (c != null) finish(c, false);
    }

    void cancel() {
        for (Contact c : contacts.values().toArray(new Contact[0])) finish(c, false);
    }

    void draw(Canvas canvas) {
        if (overlay == null) return;
        if (overlay.popup != null) overlay.popup.draw(canvas);
        else if (overlay.stroke != null) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(0xbb8dbaff);
            paint.setStrokeWidth(3.2f * dp);
            canvas.drawPath(overlay.stroke.line, paint);
        }
    }

    private final class Contact implements Runnable {
        final View key;
        final boolean delete;
        final float left, top, startX, startY, column;
        boolean glide, cancelled, canDrag, dragging, repeating;
        int dragSteps;
        Stroke stroke;
        Popup popup;

        Contact(View key, MotionEvent event) {
            this.key = key;
            float x = 0, y = 0;
            for (View v = key; v != panel; v = (View) v.getParent()) {
                x += v.getLeft();
                y += v.getTop();
            }
            left = x;
            top = y;
            startX = left + event.getX();
            startY = top + event.getY();
            column = (panel.getWidth() - 2 * margin) / panel.columns();
            delete = "delete".equals(key.getTag());
            glide = panel.canGlide(key);
            canDrag = delete || " ".equals(key.getTag());
        }

        @Override public void run() {
            if (contacts.get(key) != this || cancelled || stroke != null || dragging) return;
            if (!key.isPressed()) {
                key.setPressed(true);
                timer.postDelayed(this, delete ? 260 : 205);
            } else if (delete) {
                repeating = true;
                canDrag = false;
                key.performClick();
                if (contacts.get(key) == this) timer.postDelayed(this, 65);
            } else if (contacts.size() == 1) {
                String[] choices = panel.alternatives(key);
                if (choices.length != 0) {
                    popup = new Popup(this, choices);
                    overlay = this;
                    panel.invalidate();
                } else if ("lang".equals(key.getTag())) {
                    cancelled = true;
                    key.performLongClick();
                }
            }
        }

        void move(float localX, float localY) {
            if (cancelled) return;
            float x = left + localX, y = top + localY;
            if (popup != null) {
                popup.select(x, y);
                return;
            }
            if (stroke != null) {
                stroke.add(x, y);
                return;
            }
            if (canDrag && drag(x - startX, y - startY)) return;
            float dx = (x - startX) / column, dy = (y - startY) / row;
            float distance2 = dx * dx + dy * dy;
            if (distance2 > .16f) timer.removeCallbacks(this);
            if (glide && distance2 >= .64f) {
                key.setPressed(false);
                stroke = new Stroke(column, startX, startY);
                overlay = this;
                stroke.add(x, y);
            } else if (!glide && ((!canDrag && localX < -dp * 6) || localX > key.getWidth() + dp * 6
                    || localY < -dp * 6 || localY > key.getHeight() + dp * 6)) {
                cancelled = true;
                timer.removeCallbacks(this);
                key.setPressed(false);
            }
        }

        private boolean drag(float dx, float dy) {
            float distance = dx / dp;
            if (!dragging) {
                if (Math.abs(dy) >= Math.abs(dx)) return false;
                if (delete ? distance > -18 : Math.abs(distance) < 9) return false;
                dragging = true;
                timer.removeCallbacks(this);
                key.setPressed(true);
                overlay = this;
            }
            // Count from the initial touch so returning to delete deselects every word.
            int target = delete ? Math.max(0, Math.round(-distance / 36f)) : Math.round(distance / 12f);
            if (target != dragSteps) {
                dragSteps = target;
                keyboard.drag(delete, target);
            }
            return true;
        }

        void commit() {
            if (cancelled || repeating) return;
            if (popup != null) {
                if (popup.selected >= 0) keyboard.press(popup.values[popup.selected]);
            } else if (stroke != null) {
                stroke.commit();
            } else {
                key.performClick();
            }
        }
    }

    /** Normalized coordinates use row centers 0, 1, 2 and half-integer top-row columns. */
    private final class Stroke {
        private final Path line = new Path();
        private final float column, firstY;
        private final float[] xs = new float[384], ys = new float[384];
        private int size;

        Stroke(float column, float x, float y) {
            this.column = column;
            firstY = panel.getChildAt(0).getHeight() + row / 2;
            line.moveTo(x, y);
            add(x, y);
        }

        void add(float x, float y) {
            float u = (x - margin) / column, v = (y - firstY) / row;
            if (size > 0 && Math.abs(xs[size - 1] - u) + Math.abs(ys[size - 1] - v) < .035f) return;
            if (size == xs.length) {
                // Bound storage even if the user keeps tracing indefinitely.
                for (int i = 1; i < size / 2; i++) {
                    xs[i] = xs[i * 2];
                    ys[i] = ys[i * 2];
                }
                size /= 2;
                line.rewind();
                line.moveTo(xs[0] * column + margin, ys[0] * row + firstY);
                for (int i = 1; i < size; i++) line.lineTo(xs[i] * column + margin, ys[i] * row + firstY);
            }
            xs[size] = u;
            ys[size++] = v;
            line.lineTo(x, y);
            panel.invalidate();
        }

        void commit() {
            float x = xs[size - 1], y = ys[size - 1];
            if (x < -.2f || x > panel.columns() + .2f || y < -.75f || y > 2.75f) return;
            keyboard.swipe(Arrays.copyOf(xs, size), Arrays.copyOf(ys, size));
        }
    }

    /** A single row anchored over the pressed key. Its first choice is directly under the finger. */
    private final class Popup {
        final String[] values;
        final float left, top, cell, height, startX, startY;
        final int anchor;
        final Bitmap background;
        final float blurPad = 14 * dp;
        int selected;

        Popup(Contact touch, String[] choices) {
            int n = choices.length;
            startX = touch.startX;
            startY = touch.startY;
            height = Math.min(38 * dp, row * .69f);
            cell = Math.min((panel.getWidth() - 10 * dp) / n, Math.min(46 * dp, Math.max(36 * dp, touch.column)));
            float center = touch.left + touch.key.getWidth() / 2f;
            int availableLeft = Math.max(0, (int) ((center - 5 * dp) / cell - .4f));
            int availableRight = Math.max(0, (int) ((panel.getWidth() - center - 5 * dp) / cell - .4f));
            anchor = selected = Math.min(availableLeft, Math.max((n - 1) / 2, n - 1 - availableRight));
            left = Math.max(5 * dp, Math.min(panel.getWidth() - n * cell - 5 * dp,
                    center - (anchor + .5f) * cell));
            // Without a suggestion bar (such as in password fields) there may be no room above row one.
            top = touch.top < height * .7f ? touch.top + touch.key.getHeight() + 2 * dp
                    : Math.max(2 * dp, touch.top - (row + height) / 2);
            background = backdrop(n * cell);
            values = new String[n];
            values[anchor] = choices[0];
            int i = 1;
            for (int distance = 1; i < n; distance++) {
                if (anchor + distance < n) values[anchor + distance] = choices[i++];
                if (anchor - distance >= 0) values[anchor - distance] = choices[i++];
            }
        }

        // Render once to a software canvas so blur also works on hardware-accelerated Android 8.
        private Bitmap backdrop(float width) {
            Bitmap surface = Bitmap.createBitmap((int) Math.ceil(width + 2 * blurPad),
                    (int) Math.ceil(height + 2 * blurPad), Bitmap.Config.ARGB_8888);
            surface.setDensity(Bitmap.DENSITY_NONE);
            Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
            fill.setColor(0xff535960);
            fill.setShadowLayer(9 * dp, 0, 3 * dp, 0x66000000);
            new Canvas(surface).drawRoundRect(blurPad, blurPad, blurPad + width, blurPad + height,
                    3 * dp, 3 * dp, fill);
            return surface;
        }

        void select(float x, float y) {
            int next;
            if (y > Math.max(startY + .85f * row, top + height + .25f * row)
                    || y < Math.min(top, startY) - .8f * row
                    || x < left - .55f * cell || x > left + (values.length + .55f) * cell) next = -1;
            else if (Math.abs(x - startX) < .34f * cell && Math.abs(y - startY) < .45f * row) next = anchor;
            else next = Math.max(0, Math.min(values.length - 1, (int) ((x - left) / cell)));
            if (next != selected) {
                selected = next;
                panel.invalidate();
            }
        }

        void draw(Canvas canvas) {
            float right = left + values.length * cell;
            paint.setStyle(Paint.Style.FILL);
            panel.clearUnderPopup(canvas, paint, left, top + height / 2, right);
            canvas.drawBitmap(background, left - blurPad, top - blurPad, null);
            paint.setTextSize(Math.min(dp * 22, height * .59f));
            float baseline = top + (height - paint.ascent() - paint.descent()) / 2;
            for (int i = 0; i < values.length; i++) {
                float cx = left + (i + .5f) * cell;
                if (i == selected) {
                    paint.setColor(0xffa8c8ff);
                    float half = cell / 2 - 3 * dp;
                    canvas.drawRoundRect(cx - half, top + 3 * dp, cx + half, top + height - 3 * dp,
                            2 * dp, 2 * dp, paint);
                }
                paint.setColor(i == selected ? 0xff102f58 : 0xfff9faff);
                canvas.drawText(values[i].equals("emoji") ? "☺" : values[i], cx, baseline, paint);
            }
        }
    }
}

package io.py2nium.e2e.fixture;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

public class FixtureActivity extends Activity {
    private static final int MATCH_PARENT = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int SCROLL_ROW_COUNT = 50;

    private int clicks;
    private int moves;
    private int multi;
    private int scroll;
    private TextView telemetry;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setId(R.id.fixture_root);
        root.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFocusableInTouchMode(true);
        root.setPadding(dp(12), dp(4), dp(12), dp(4));

        telemetry = new TextView(this);
        telemetry.setId(R.id.telemetry);
        root.addView(telemetry);
        updateTelemetry();

        root.addView(createCounterButton(), MATCH_PARENT, dp(48));
        root.addView(createEditField(), MATCH_PARENT, dp(48));
        root.addView(createTouchPatternView(), MATCH_PARENT, dp(94));
        root.addView(createScrollArea(), new LinearLayout.LayoutParams(MATCH_PARENT, 0, 1));

        setContentView(root);
        root.requestFocus();
    }

    private Button createCounterButton() {
        Button button = new Button(this);
        button.setId(R.id.counter_button);
        button.setAllCaps(false);
        button.setText("E2E Counter");
        button.setOnClickListener(v -> {
            clicks++;
            updateTelemetry();
        });
        return button;
    }

    private EditText createEditField() {
        EditText edit = new EditText(this);
        edit.setId(R.id.edit);
        edit.setSingleLine();
        edit.setShowSoftInputOnFocus(false);
        edit.setText("fixture seed");
        return edit;
    }

    private View createTouchPatternView() {
        PatternTouchView pattern = new PatternTouchView(this, () -> {
            moves++;
            updateTelemetry();
        }, () -> {
            multi++;
            updateTelemetry();
        });
        pattern.setId(R.id.touch_area);
        pattern.setContentDescription("E2E image and touch area");
        return pattern;
    }

    private ScrollView createScrollArea() {
        ScrollView scroller = new ScrollView(this);
        scroller.setId(R.id.scroll_area);
        scroller.setOnScrollChangeListener((v, x, y, oldX, oldY) -> {
            scroll = y;
            updateTelemetry();
        });

        LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < SCROLL_ROW_COUNT; i++) {
            TextView row = new TextView(this);
            row.setText("E2E row " + i);
            rows.addView(row, MATCH_PARENT, dp(42));
        }
        scroller.addView(rows);
        return scroller;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void updateTelemetry() {
        telemetry.setText(
                "clicks=" + clicks
                        + " moves=" + moves
                        + " multi=" + multi
                        + " scroll=" + scroll
        );
    }

    /** Deterministic color-grid view used for both touch gestures and OpenCV template matching. */
    private static final class PatternTouchView extends View {
        private static final int GRID_COLS = 17;
        private static final int GRID_ROWS = 7;
        private static final int[] COLORS = {
                0xff19395e, 0xffe67312, 0xffb93275, 0xff21bd82, 0xff2768de
        };

        private final Paint paint = new Paint();
        private final Runnable onMove;
        private final Runnable onPointerDown;

        PatternTouchView(Context context, Runnable onMove, Runnable onPointerDown) {
            super(context);
            this.onMove = onMove;
            this.onPointerDown = onPointerDown;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            for (int y = 0; y < GRID_ROWS; y++) {
                for (int x = 0; x < GRID_COLS; x++) {
                    int colorIndex = (x * y + x * x + 3 * y + y * y) % COLORS.length;
                    paint.setColor(COLORS[colorIndex]);
                    canvas.drawRect(
                            x * getWidth() / (float) GRID_COLS,
                            y * getHeight() / (float) GRID_ROWS,
                            (x + 1) * getWidth() / (float) GRID_COLS,
                            (y + 1) * getHeight() / (float) GRID_ROWS,
                            paint
                    );
                }
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_MOVE) {
                onMove.run();
            } else if (action == MotionEvent.ACTION_POINTER_DOWN) {
                onPointerDown.run();
            }
            return true;
        }
    }
}

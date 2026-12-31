package com.imu.notes;
import android.app.Activity;
import android.os.*;
import android.view.View;
import android.widget.*;
import java.io.File;
import java.util.*;
import org.json.*;

public class QuickNote extends Activity {
    JSONArray subs = new JSONArray(), chaps = new JSONArray();

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setFinishOnTouchOutside(false);
        Server s = MainActivity.server != null ? MainActivity.server
                : new Server(new File(Environment.getExternalStorageDirectory(), "NOTES"), getCacheDir(), null, null);
        try { synchronized (s) { subs = s.load().getJSONArray("subjects"); } }
        catch (Exception e) { Toast.makeText(this, "Pehle Notes app khol kar permission do", Toast.LENGTH_LONG).show(); finish(); return; }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(40, 20, 40, 20);
        Spinner sp = new Spinner(this), cp = new Spinner(this);
        EditText title = new EditText(this), text = new EditText(this);
        title.setHint("Title");
        text.setHint("Note likho");
        text.setMinLines(4);
        text.setMaxLines(8);
        Button save = new Button(this), cancel = new Button(this);
        save.setText("Save");
        cancel.setText("Cancel");
        for (View v : new View[]{sp, cp, title, text, save, cancel}) box.addView(v);
        fill(sp, subs);
        sp.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> a, View v, int i, long id) {
                chaps = i == 0 ? new JSONArray() : subs.optJSONObject(i - 1).optJSONArray("chapters");
                fill(cp, chaps);
            }
            public void onNothingSelected(AdapterView<?> a) { }
        });
        cancel.setOnClickListener(v -> finish());
        save.setOnClickListener(v -> {
            int i = sp.getSelectedItemPosition(), j = cp.getSelectedItemPosition();
            String sid = i > 0 ? subs.optJSONObject(i - 1).optString("id") : null;
            String cid = j > 0 ? chaps.optJSONObject(j - 1).optString("id") : null;
            try {
                s.quick(sid, cid, title.getText().toString().trim(), text.getText().toString());
                MainActivity.stale = true;
                Toast.makeText(this, "Note save ho gaya", Toast.LENGTH_SHORT).show();
                finish();
            } catch (Exception e) { Toast.makeText(this, "Save nahi hua", Toast.LENGTH_LONG).show(); }
        });
        ScrollView sv = new ScrollView(this);
        sv.addView(box);
        setContentView(sv);
    }

    void fill(Spinner sp, JSONArray a) {
        List<String> l = new ArrayList<>();
        l.add("— Temporary —");
        for (int i = 0; i < a.length(); i++) l.add(a.optJSONObject(i).optString("name"));
        sp.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, l));
    }
}

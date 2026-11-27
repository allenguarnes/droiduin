package com.example.widgets;

import android.app.Activity;
import android.os.Bundle;
import android.widget.ArrayAdapter;
import android.widget.ListView;
import android.widget.SimpleAdapter;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** A ListView of two-line framework items (simple_list_item_2) with dividers. */
public class ListActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ListView list = new ListView(this);
        list.setId(R.id.list);
        List<Map<String, String>> rows = new ArrayList<>();
        for (int i = 1; i <= 30; i++) {
            Map<String, String> row = new HashMap<>();
            row.put("title", "Item " + i);
            row.put("subtitle", "Secondary text for item " + i);
            rows.add(row);
        }
        list.setAdapter(new SimpleAdapter(this, rows, android.R.layout.simple_list_item_2,
                new String[] {"title", "subtitle"}, new int[] {android.R.id.text1, android.R.id.text2}));
        setContentView(list);
    }
}

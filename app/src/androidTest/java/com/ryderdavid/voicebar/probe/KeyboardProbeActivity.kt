package com.ryderdavid.voicebar.probe

/** A local scratch editor for testing the installed IME without touching a real message or note. */
class KeyboardProbeActivity : android.app.Activity() {
    override fun onCreate(state: android.os.Bundle?) {
        super.onCreate(state)
        val root = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
        }
        root.addView(android.widget.TextView(this).apply {
            text = "Voicebar keyboard check — local scratch text"
            textSize = 20f
        })
        val editor = android.widget.EditText(this).apply {
            id = 1001
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_NONE
            hint = "Type here to check Voicebar"
            textSize = 24f
            minLines = 3
            intent.getStringExtra("text")?.let { setText(it); setSelection(it.length) }
        }
        root.addView(editor)
        root.addView(android.widget.Button(this).apply {
            text = "Clear test text"
            setOnClickListener { editor.text.clear(); editor.requestFocus() }
        })
        setContentView(root)
        editor.requestFocus()
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }
}

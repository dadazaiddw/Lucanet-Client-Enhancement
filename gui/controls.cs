using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Windows.Forms;

// 合成整棵导航控件树，原生子窗口也在完整绘制后一起呈现，避免切页残影。
internal sealed class NavigationSurface : Panel {
    protected override CreateParams CreateParams {
        get { var parameters=base.CreateParams;parameters.ExStyle|=0x02000000;return parameters; } // WS_EX_COMPOSITED
    }
}

internal enum NavigationGlyph { Settings, Back }

// 图标随按钮尺寸绘制，避免依赖符号字体；图标与文字共用按钮的点击和键盘语义。
internal sealed class NavigationIconButton : Button {
    private readonly NavigationGlyph glyph;
    internal NavigationIconButton(NavigationGlyph glyph) {
        this.glyph = glyph;
        SetStyle(ControlStyles.OptimizedDoubleBuffer | ControlStyles.ResizeRedraw, true);
    }
    protected override void OnPaint(PaintEventArgs e) {
        base.OnPaint(e);
        GraphicsState state = e.Graphics.Save();
        try {
            e.Graphics.SmoothingMode = SmoothingMode.AntiAlias;
            float scale = Height / 44F;
            float x = glyph == NavigationGlyph.Back ? 22F * scale : Width / 2F;
            float y = Height / 2F;
            if (glyph == NavigationGlyph.Settings) scale *= 2F / 3F;
            using (var pen = new Pen(Enabled ? ForeColor : SystemColors.GrayText, 1.7F * scale)) {
                pen.StartCap = LineCap.Round; pen.EndCap = LineCap.Round; pen.LineJoin = LineJoin.Round;
                if (glyph == NavigationGlyph.Back) {
                    e.Graphics.DrawLine(pen, x - 7 * scale, y, x + 7 * scale, y);
                    e.Graphics.DrawLines(pen, new[] {new PointF(x - scale, y - 6 * scale),
                        new PointF(x - 7 * scale, y), new PointF(x - scale, y + 6 * scale)});
                } else {
                    var points = new PointF[32];
                    for (int tooth = 0; tooth < 8; tooth++) {
                        for (int corner = 0; corner < 4; corner++) {
                            double angle = (tooth * 45 + new[] {-17, -12, 12, 17}[corner]) * Math.PI / 180;
                            float radius = (corner == 0 || corner == 3 ? 8F : 11F) * scale;
                            points[tooth * 4 + corner] = new PointF(x + (float)Math.Cos(angle) * radius, y + (float)Math.Sin(angle) * radius);
                        }
                    }
                    e.Graphics.DrawPolygon(pen, points);
                    e.Graphics.DrawEllipse(pen, x - 3.5F * scale, y - 3.5F * scale, 7F * scale, 7F * scale);
                }
            }
        } finally { e.Graphics.Restore(state); }
    }
}

// 设置行的开关：保留 CheckBox 键盘/辅助功能语义，紫色与 Lucanet 主操作一致。
internal class SettingToggle : CheckBox {
    private bool hovered, pressed;
    internal SettingToggle() {
        AutoSize = false; Size = new Size(48, 26); MinimumSize = new Size(48, 26);
        Cursor = Cursors.Hand; UseVisualStyleBackColor = false; FlatStyle = FlatStyle.Flat;
        SetStyle(ControlStyles.UserPaint | ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.ResizeRedraw, true);
    }

    private Color SurfaceColor {
        get {
            // 原生 CheckBox 的 BackColor/主题背景可能带入紫色矩形，圆角外必须与设置行一致。
            for (Control parent = Parent; parent != null; parent = parent.Parent)
                if (parent.BackColor.A == 255) return parent.BackColor;
            return SystemColors.Window;
        }
    }

    protected override void OnPaintBackground(PaintEventArgs e) {
        using (var background = new SolidBrush(SurfaceColor)) e.Graphics.FillRectangle(background, ClientRectangle);
    }

    protected override void OnPaint(PaintEventArgs e) {
        // 不调用 CheckBox/ButtonBase 的绘制，避免主题背景、原生焦点框或旧帧留在圆角外。
        OnPaintBackground(e);
        GraphicsState state = e.Graphics.Save();
        try {
            e.Graphics.SmoothingMode = SmoothingMode.AntiAlias;
            float scale = Math.Max(1F, Math.Min(Width / 48F, Height / 26F));
            float pad = 3F * scale;
            var track = new RectangleF(pad, pad, Math.Max(1F, Width - pad * 2), Math.Max(1F, Height - pad * 2));
            Color color = !Enabled ? (Checked ? Color.FromArgb(200, 182, 219) : Color.FromArgb(220, 225, 231))
                : Checked ? (pressed ? Color.FromArgb(120, 47, 182) : hovered ? Color.FromArgb(137, 59, 201) : ModernPaint.Purple)
                : pressed ? Color.FromArgb(135, 148, 163) : hovered ? Color.FromArgb(158, 171, 186) : Color.FromArgb(176, 186, 197);
            using (var path = Capsule(track)) using (var brush = new SolidBrush(color)) e.Graphics.FillPath(brush, path);

            float inset = 3F * scale, diameter = Math.Max(1F, track.Height - inset * 2);
            float x = Checked ? track.Right - inset - diameter : track.Left + inset;
            using (var brush = new SolidBrush(Enabled ? Color.White : Color.FromArgb(247, 248, 250)))
                e.Graphics.FillEllipse(brush, x, track.Top + inset, diameter, diameter);

            // 焦点使用轨道外侧的细圆角描边，仅键盘导航时显示，不再画矩形虚线框。
            if (Enabled && Focused && ShowFocusCues) {
                var focus = track; focus.Inflate(1.5F * scale, 1.5F * scale);
                using (var path = Capsule(focus)) using (var pen = new Pen(ModernPaint.Purple, Math.Max(1F, scale)))
                    e.Graphics.DrawPath(pen, path);
            }
        } finally { e.Graphics.Restore(state); }
    }

    private static GraphicsPath Capsule(RectangleF bounds) {
        var path = new GraphicsPath();
        float diameter = Math.Min(bounds.Width, bounds.Height);
        path.AddArc(bounds.Left, bounds.Top, diameter, diameter, 90, 180);
        path.AddArc(bounds.Right - diameter, bounds.Top, diameter, diameter, 270, 180);
        path.CloseFigure(); return path;
    }

    protected override void OnMouseEnter(EventArgs e) { base.OnMouseEnter(e); hovered = true; Invalidate(); }
    protected override void OnMouseLeave(EventArgs e) { base.OnMouseLeave(e); hovered = false; pressed = false; Invalidate(); }
    protected override void OnMouseDown(MouseEventArgs e) { base.OnMouseDown(e); if (e.Button == MouseButtons.Left && Enabled) pressed = true; Invalidate(); }
    protected override void OnMouseUp(MouseEventArgs e) { base.OnMouseUp(e); pressed = false; Invalidate(); }
    protected override void OnKeyDown(KeyEventArgs e) { base.OnKeyDown(e); if (e.KeyCode == Keys.Space && Enabled) { pressed = true; Invalidate(); } }
    protected override void OnKeyUp(KeyEventArgs e) { base.OnKeyUp(e); pressed = false; Invalidate(); }
    protected override void OnMouseCaptureChanged(EventArgs e) { base.OnMouseCaptureChanged(e); if (!Capture) { pressed = false; Invalidate(); } }
    protected override void OnCheckedChanged(EventArgs e) { base.OnCheckedChanged(e); Invalidate(); }
    protected override void OnEnabledChanged(EventArgs e) {
        base.OnEnabledChanged(e);
        if (!Enabled) { hovered = false; pressed = false; }
        Invalidate();
    }
    protected override void OnGotFocus(EventArgs e) { base.OnGotFocus(e); Invalidate(); }
    protected override void OnLostFocus(EventArgs e) { base.OnLostFocus(e); pressed = false; Invalidate(); }
    protected override void OnChangeUICues(UICuesEventArgs e) { base.OnChangeUICues(e); Invalidate(); }
    protected override void OnParentBackColorChanged(EventArgs e) { base.OnParentBackColorChanged(e); Invalidate(); }
}

// 现代化外观：圆角卡片与圆角按钮的共用绘制，仅改变外观，不影响布局。
internal static class ModernPaint {
    internal static readonly Color Border = Color.FromArgb(228, 232, 238);
    internal static readonly Color Purple = Color.FromArgb(149, 71, 211);
    internal static GraphicsPath Round(RectangleF r, float radius) {
        var path = new GraphicsPath();
        float d = Math.Max(1F, Math.Min(radius * 2, Math.Min(r.Width, r.Height)));
        path.AddArc(r.Left, r.Top, d, d, 180, 90);
        path.AddArc(r.Right - d, r.Top, d, d, 270, 90);
        path.AddArc(r.Right - d, r.Bottom - d, d, d, 0, 90);
        path.AddArc(r.Left, r.Bottom - d, d, d, 90, 90);
        path.CloseFigure(); return path;
    }
    internal static Color ParentColor(Control control) {
        for (Control parent = control.Parent; parent != null; parent = parent.Parent)
            if (parent.BackColor.A == 255) return parent.BackColor;
        return SystemColors.Control;
    }
    // 卡片保持白色背景（子控件继承白底），圆角外侧用父容器颜色补齐。
    internal static void MakeCard(Control card, float radius = 8F) {
        card.BackColor = Color.White;
        card.Paint += delegate(object sender, PaintEventArgs e) {
            var g = e.Graphics;
            using (var outside = new SolidBrush(ParentColor(card))) g.FillRectangle(outside, card.ClientRectangle);
            GraphicsState state = g.Save();
            try {
                g.SmoothingMode = SmoothingMode.AntiAlias;
                float scale = g.DpiX / 96F;
                var bounds = new RectangleF(0.5F, 0.5F, Math.Max(1F, card.Width - 1F), Math.Max(1F, card.Height - 1F));
                using (var path = Round(bounds, radius * scale)) using (var fill = new SolidBrush(Color.White)) using (var pen = new Pen(Border, 1F)) {
                    g.FillPath(fill, path); g.DrawPath(pen, path);
                }
            } finally { g.Restore(state); }
        };
        card.Resize += delegate { card.Invalidate(); };
    }
}

// 圆角按钮：保留 Button 的点击、键盘与辅助功能语义，仅自绘外观。
internal sealed class ModernButton : Button {
    private bool hovered, pressed;
    internal bool Primary { get; set; }
    internal bool Sidebar { get; set; }
    internal bool SelectedPage { get; set; }
    internal ModernButton() {
        SetStyle(ControlStyles.UserPaint | ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.ResizeRedraw, true);
        FlatStyle = FlatStyle.Flat; FlatAppearance.BorderSize = 0; UseVisualStyleBackColor = false; Cursor = Cursors.Hand;
    }
    protected override void OnPaint(PaintEventArgs e) {
        var g = e.Graphics;
        using (var outside = new SolidBrush(ModernPaint.ParentColor(this))) g.FillRectangle(outside, ClientRectangle);
        GraphicsState state = g.Save();
        try {
            g.SmoothingMode = SmoothingMode.AntiAlias;
            float scale = g.DpiX / 96F;
            Color fill, border, text;
            if (Sidebar) {
                fill = SelectedPage ? ModernPaint.Purple : pressed ? Color.FromArgb(32, 73, 90) : hovered ? FlatAppearance.MouseOverBackColor : BackColor;
                border = fill; text = ForeColor;
            } else if (Primary) {
                fill = !Enabled ? Color.FromArgb(229, 219, 239) : pressed ? Color.FromArgb(120, 47, 182) : hovered ? Color.FromArgb(137, 59, 201) : ModernPaint.Purple;
                border = fill; text = Enabled ? Color.White : Color.FromArgb(109, 88, 131);
            } else {
                fill = !Enabled ? Color.FromArgb(247, 248, 250) : pressed ? Color.FromArgb(236, 226, 248) : hovered ? Color.FromArgb(246, 240, 253) : Color.White;
                border = !Enabled ? Color.FromArgb(232, 236, 241) : hovered || pressed ? Color.FromArgb(203, 178, 232) : Color.FromArgb(214, 221, 229);
                text = Enabled ? ForeColor : Color.FromArgb(113, 125, 138);
            }
            var bounds = new RectangleF(0.5F, 0.5F, Math.Max(1F, Width - 1F), Math.Max(1F, Height - 1F));
            if (Sidebar) bounds.Inflate(0, -2F * scale);
            using (var path = ModernPaint.Round(bounds, 8F * scale)) using (var brush = new SolidBrush(fill)) using (var pen = new Pen(border, 1F)) {
                g.FillPath(brush, path); g.DrawPath(pen, path);
            }
            if (SelectedPage) {
                using (var indicator = ModernPaint.Round(new RectangleF(6 * scale, Height / 4F, 3 * scale, Height / 2F), 1.5F * scale))
                    g.FillPath(Brushes.White, indicator);
            }
            if (Enabled && Focused && ShowFocusCues) {
                var focus = bounds; focus.Inflate(-2.5F * scale, -2.5F * scale);
                using (var path = ModernPaint.Round(focus, 6F * scale)) using (var pen = new Pen(Primary || Sidebar ? Color.FromArgb(225, 205, 246) : ModernPaint.Purple, Math.Max(1F, scale)))
                    g.DrawPath(pen, path);
            }
            var label = new Rectangle(Padding.Left, Padding.Top, Math.Max(1, Width - Padding.Horizontal), Math.Max(1, Height - Padding.Vertical));
            var align = Sidebar ? TextFormatFlags.Left : TextFormatFlags.HorizontalCenter;
            TextRenderer.DrawText(g, Text, Font, label, text, align | TextFormatFlags.VerticalCenter | TextFormatFlags.SingleLine | TextFormatFlags.EndEllipsis);
        } finally { g.Restore(state); }
    }
    protected override void OnMouseEnter(EventArgs e) { base.OnMouseEnter(e); hovered = true; Invalidate(); }
    protected override void OnMouseLeave(EventArgs e) { base.OnMouseLeave(e); hovered = false; pressed = false; Invalidate(); }
    protected override void OnMouseDown(MouseEventArgs e) { base.OnMouseDown(e); if (e.Button == MouseButtons.Left && Enabled) pressed = true; Invalidate(); }
    protected override void OnMouseUp(MouseEventArgs e) { base.OnMouseUp(e); pressed = false; Invalidate(); }
    protected override void OnKeyDown(KeyEventArgs e) { base.OnKeyDown(e); if (e.KeyCode == Keys.Space) { pressed = true; Invalidate(); } }
    protected override void OnKeyUp(KeyEventArgs e) { base.OnKeyUp(e); pressed = false; Invalidate(); }
    protected override void OnMouseCaptureChanged(EventArgs e) { base.OnMouseCaptureChanged(e); if (!Capture) { pressed = false; Invalidate(); } }
    protected override void OnChangeUICues(UICuesEventArgs e) { base.OnChangeUICues(e); Invalidate(); }
    protected override void OnEnabledChanged(EventArgs e) { base.OnEnabledChanged(e); if (!Enabled) { hovered = false; pressed = false; } Invalidate(); }
    protected override void OnGotFocus(EventArgs e) { base.OnGotFocus(e); Invalidate(); }
    protected override void OnLostFocus(EventArgs e) { base.OnLostFocus(e); pressed = false; Invalidate(); }
    protected override void OnTextChanged(EventArgs e) { base.OnTextChanged(e); Invalidate(); }
    protected override void OnForeColorChanged(EventArgs e) { base.OnForeColorChanged(e); Invalidate(); }
}

internal sealed class AppMark : Control {
    internal AppMark() {
        Size = new Size(72,72);
        SetStyle(ControlStyles.UserPaint | ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.ResizeRedraw, true);
    }
    public override Size GetPreferredSize(Size proposedSize) {
        // 父布局必须为完整正方形预留高度，不能按单行文字高度裁剪图标。
        int edge = Math.Max(Width, Height);
        return new Size(edge, edge);
    }
    protected override void OnPaint(PaintEventArgs e) {
        int edge = Math.Min(ClientSize.Width, ClientSize.Height);
        if (edge == 0) return;
        var graphics = e.Graphics;
        var state = graphics.Save();
        try {
            graphics.SmoothingMode = SmoothingMode.AntiAlias;
            graphics.TranslateTransform(ClientSize.Width / 2F, ClientSize.Height / 2F);
            graphics.ScaleTransform(edge / 32F, edge / 32F);
            using (var corner = new GraphicsPath())
            using (var blue = new SolidBrush(Color.FromArgb(0, 42, 66)))
            using (var violet = new SolidBrush(Color.FromArgb(151, 40, 255))) {
                corner.AddLine(-13.5F, -12.5F, -6F, -12.5F);
                corner.AddLine(-6F, 4.5F, 3F, 4.5F);
                corner.AddLine(3F, 12.5F, -7.5F, 12.5F);
                corner.AddArc(-13.5F, 0.5F, 12F, 12F, 90, 90);
                corner.CloseFigure();
                graphics.FillPath(blue, corner);
                graphics.RotateTransform(180);
                graphics.FillPath(violet, corner);
            }
        } finally { graphics.Restore(state); }
    }
}

internal static class ClientIcon {
    internal static Icon Load() {
        using (var stream = typeof(ClientIcon).Assembly.GetManifestResourceStream("Lucanet.ClientIcon")) {
            if (stream == null) return (Icon)SystemIcons.Application.Clone();
            using (var icon = new Icon(stream, 32, 32)) return (Icon)icon.Clone();
        }
    }
}

// 避免 NumericUpDown 的 PreferredSize 与 TableLayoutPanel.AutoSize/双向 Anchor 相互反馈。
// 每次布局只从字体计算尺寸，不读取上一次被父容器拉伸后的宽度。
internal sealed class RefreshIntervalControl : Panel {
    internal NumericUpDown Seconds { get; private set; }
    private readonly Label unit;
    internal RefreshIntervalControl(int value) {
        Name = "refreshInterval"; AutoSize = true; AutoSizeMode = AutoSizeMode.GrowAndShrink;
        Margin = new Padding(0); Padding = new Padding(0); Anchor = AnchorStyles.Right;
        Seconds = new NumericUpDown { Name = "refreshSeconds", Minimum = GuiSettingsStore.MinimumSeconds,
            Maximum = GuiSettingsStore.MaximumSeconds, Value = value, TextAlign = HorizontalAlignment.Center,
            Margin = new Padding(0), Anchor = AnchorStyles.Top | AnchorStyles.Left, AccessibleName = "刷新间隔（秒）" };
        unit = new Label { Name = "refreshUnit", Text = "秒", AutoSize = true,
            Margin = new Padding(0), ForeColor = Color.FromArgb(21,43,57), Anchor = AnchorStyles.Top | AnchorStyles.Left };
        Controls.Add(Seconds); Controls.Add(unit);
    }
    private Size InputSize() {
        float scale = Font.Height / 17F;
        int textWidth = TextRenderer.MeasureText("300", Font, Size.Empty, TextFormatFlags.NoPadding | TextFormatFlags.SingleLine).Width;
        return new Size(Math.Max((int)Math.Ceiling(64 * scale), textWidth + (int)Math.Ceiling(30 * scale)), Seconds.PreferredHeight);
    }
    private int Gap { get { return Math.Max(4, (int)Math.Round(4 * Font.Height / 17F)); } }
    public override Size GetPreferredSize(Size proposedSize) {
        if (Seconds == null || unit == null) return base.GetPreferredSize(proposedSize);
        Size input = InputSize(), label = unit.GetPreferredSize(Size.Empty);
        return new Size(input.Width + Gap + label.Width, Math.Max(input.Height, label.Height));
    }
    protected override void OnLayout(LayoutEventArgs e) {
        base.OnLayout(e);
        if (Seconds == null || unit == null) return;
        Size input = InputSize(), label = unit.GetPreferredSize(Size.Empty);
        int rowHeight = Math.Max(input.Height, label.Height);
        Seconds.SetBounds(0, (rowHeight-input.Height)/2, input.Width, input.Height);
        unit.SetBounds(input.Width+Gap, (rowHeight-label.Height)/2, label.Width, label.Height);
    }
    protected override void OnFontChanged(EventArgs e) { base.OnFontChanged(e); PerformLayout(); }
}

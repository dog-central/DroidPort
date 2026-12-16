using System;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Text.RegularExpressions;
using System.Windows.Forms;

[assembly: System.Reflection.AssemblyProduct("DroidPort")]
[assembly: System.Reflection.AssemblyFileVersion("0.1.0.7")]
[assembly: System.Reflection.AssemblyInformationalVersion("0.1.0-alpha.7")]

public sealed class Viewer : Form {
    readonly TextBox address = new TextBox();
    readonly ComboBox browsers = new ComboBox();
    readonly Label status = new Label();
    sealed class Browser {
        public string Name, Path;
        public override string ToString() { return Name; }
    }

    public static string Target(string input) {
        var match = Regex.Match(input.Trim(), @"\Ahttps://((?:[a-z0-9-]+\.)+ts\.net|100\.(?:6[4-9]|[7-9][0-9]|1[01][0-9]|12[0-7])(?:\.(?:0|[1-9][0-9]{0,2})){2}):8443/?\z",
            RegexOptions.IgnoreCase | RegexOptions.CultureInvariant);
        Uri uri;
        if (!match.Success || !Uri.TryCreate(input.Trim(), UriKind.Absolute, out uri)) return null;
        if (uri.HostNameType != UriHostNameType.IPv4 && !uri.Host.EndsWith(".ts.net")) return null;
        return uri.GetLeftPart(UriPartial.Authority) + "/";
    }

    void Detect(string name, string relative) {
        foreach (var folder in new [] { Environment.SpecialFolder.ProgramFiles,
            Environment.SpecialFolder.ProgramFilesX86, Environment.SpecialFolder.LocalApplicationData }) {
            var root = Environment.GetFolderPath(folder);
            if (root.Length == 0) continue;
            var path = Path.Combine(root, relative);
            if (File.Exists(path)) {
                browsers.Items.Add(new Browser { Name = name, Path = path });
                return;
            }
        }
    }

    Viewer() {
        Text = "DroidPort · Windows";
        StartPosition = FormStartPosition.CenterScreen;
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = false;
        Font = new Font("Malgun Gothic", 10);
        AutoScaleMode = AutoScaleMode.Dpi;
        AutoScaleDimensions = new SizeF(96,96);
        BackColor = Color.FromArgb(18,33,43);
        ForeColor = Color.White;
        ClientSize = new Size(480,267);
        Controls.Add(new Label {Text="DroidPort", Font=new Font(Font.FontFamily,18,FontStyle.Bold),
            Bounds=new Rectangle(22,16,420,41)});
        Controls.Add(new Label {Text="Android에 표시된 HTTPS 주소를 붙여넣으세요.",
            Bounds=new Rectangle(24,68,430,25)});
        address.SetBounds(24,98,432,30);
        Controls.Add(address);
        browsers.DropDownStyle = ComboBoxStyle.DropDownList;
        browsers.SetBounds(24,151,195,32);
        Controls.Add(browsers);
        Detect("Google Chrome", @"Google\Chrome\Application\chrome.exe");
        Detect("Microsoft Edge", @"Microsoft\Edge\Application\msedge.exe");
        var open = new Button { Text="전용 창으로 연결", Bounds=new Rectangle(231,141,225,45),
            FlatStyle=FlatStyle.Flat, BackColor=Color.FromArgb(124,232,197), ForeColor=BackColor };
        open.Click += Connect;
        Controls.Add(open);
        AcceptButton = open;
        status.SetBounds(24,202,432,56);
        status.ForeColor = Color.FromArgb(183,204,213);
        Controls.Add(status);
        open.Enabled = browsers.Items.Count > 0;
        if (open.Enabled) browsers.SelectedIndex = 0;
        status.Text = open.Enabled ? "같은 Tailnet에 연결하세요. 비밀번호는 브라우저에서 입력합니다." :
            "Chrome 또는 Edge를 기본 경로에 설치하세요.";
    }

    void Connect(object sender, EventArgs args) {
        var url = Target(address.Text);
        if (url == null) {
            status.Text = "주소를 확인하세요. 예) https://droidport.example.ts.net:8443";
            return;
        }
        try {
            var browser = (Browser)browsers.SelectedItem;
            Process.Start(new ProcessStartInfo(browser.Path, "--app=" + url) { UseShellExecute=false });
            Close();
        } catch (System.ComponentModel.Win32Exception) {
            status.Text = "브라우저 실행 실패. 설치 상태를 확인하세요.";
        }
    }

    [STAThread]
    static void Main() {
        Application.EnableVisualStyles();
        Application.Run(new Viewer());
    }
}

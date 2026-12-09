using System;
using System.Drawing;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices;
using System.Threading.Tasks;
using System.Windows.Forms;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;

namespace LectureCam
{
    /// <summary>
    /// The Lecture Cam Plus Ultra window. The app's screens run inside an embedded WebView2 view
    /// (the same engine Teams and Office use), from files on this PC. Nothing opens in a browser
    /// and nothing is loaded from the internet.
    /// </summary>
    public partial class MainForm : Form
    {
        private const string Host = "lecturecam.example";   // reserved name: can never reach a real website
        private const string FilesHost = "files.lecturecam.example";
        private readonly WebView2 web;
        private readonly string dataDir;
        private bool closeConfirmed;

        // Global shortcut Ctrl+Alt+B = bookmark, claimed only while a recording runs.
        [DllImport("user32.dll", SetLastError = true)] private static extern bool RegisterHotKey(IntPtr hWnd, int id, uint fsModifiers, uint vk);
        [DllImport("user32.dll", SetLastError = true)] private static extern bool UnregisterHotKey(IntPtr hWnd, int id);
        private const int WM_HOTKEY = 0x0312, HOTKEY_ID = 0xB00C;
        private const uint MOD_ALT = 0x0001, MOD_CONTROL = 0x0002, MOD_NOREPEAT = 0x4000;
        private bool hotkeyOn;

        public MainForm()
        {
            Text = "Lecture Cam Plus Ultra";
            StartPosition = FormStartPosition.CenterScreen;
            Size = new Size(1100, 900);
            MinimumSize = new Size(520, 520);
            BackColor = Color.FromArgb(18, 19, 20);
            try { Icon = Icon.ExtractAssociatedIcon(Application.ExecutablePath); } catch { }
            CleanAfterUpdate();   // removes what an update moved aside (Updater.cs)

            dataDir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "LecCamPlusUltra");   // own data folder: never shares settings with the original Lecture Cam Plus Ultra
            web = new WebView2 { Dock = DockStyle.Fill, DefaultBackgroundColor = Color.FromArgb(18, 19, 20) };
            Controls.Add(web);

            Load += async (s, e) => await StartAsync();
            FormClosing += OnFormClosing;
            FormClosed += (s2, e2) => { try { StopAi(); aiDownload?.Cancel(); StopLoop(); lock (ffRuns) foreach (var p in ffRuns.Values) try { p.Kill(); } catch { } } catch { } };   // the study notes AI doesn't keep running after the app closes
        }

        private async Task StartAsync()
        {
            string appDir = Path.Combine(dataDir, "app");
            string binDir = Path.Combine(dataDir, "bin");
            try
            {
                Directory.CreateDirectory(appDir);
                Directory.CreateDirectory(binDir);

                // The page and the small WebView2 loader are packed inside this .exe.
                WriteResource("app.html", Path.Combine(appDir, "index.html"), true);
                WriteResource("lame.all.js", Path.Combine(appDir, "lame.all.js"), true);   // MP3 encoder, if this build includes it
                if (WriteResource("WebView2Loader.dll", Path.Combine(binDir, "WebView2Loader.dll"), false))
                    CoreWebView2Environment.SetLoaderDllFolderPath(binDir);

                // Keep recording timers running at full speed while the window is minimised or covered.
                var options = new CoreWebView2EnvironmentOptions("--autoplay-policy=no-user-gesture-required "
                    + "--disable-background-timer-throttling --disable-renderer-backgrounding --disable-backgrounding-occluded-windows");
                var env = await CoreWebView2Environment.CreateAsync(null, Path.Combine(dataDir, "webview"), options);
                await web.EnsureCoreWebView2Async(env);

                CoreWebView2 core = web.CoreWebView2;
                core.Settings.AreDevToolsEnabled = false;
                core.Settings.IsStatusBarEnabled = false;
                core.Settings.IsZoomControlEnabled = true;
                core.Settings.AreBrowserAcceleratorKeysEnabled = false;   // no browser shortcuts like Ctrl+P / F5

                // Serve the app from this PC's folder under a private secure address (needed for screen capture).
                core.SetVirtualHostNameToFolderMapping(Host, appDir, CoreWebView2HostResourceAccessKind.Allow);
                // The Library shows (and plays) the files in Documents\Lecture Cam Plus Ultra through this private address.
                try { Directory.CreateDirectory(MainFolder); core.SetVirtualHostNameToFolderMapping(FilesHost, MainFolder, CoreWebView2HostResourceAccessKind.Allow); } catch { }
                // The translation pack (Translate.cs), downloaded once when asked, served from a private address.
                try { ServeTranslationPack(core); } catch { }

                // Allow the microphone and file saving for our own page; refuse everything else (e.g. location).
                core.PermissionRequested += (s, e) =>
                {
                    bool ours = e.Uri != null && e.Uri.StartsWith("https://" + Host + "/", StringComparison.OrdinalIgnoreCase);
                    e.State = ours && e.PermissionKind != CoreWebView2PermissionKind.Geolocation
                        ? CoreWebView2PermissionState.Allow
                        : CoreWebView2PermissionState.Deny;
                };
                // Never open pop-up windows or other sites.
                core.NewWindowRequested += (s, e) => { e.Handled = true; };
                core.NavigationStarting += (s, e) =>
                {
                    if (!e.Uri.StartsWith("https://" + Host + "/", StringComparison.OrdinalIgnoreCase) &&
                        !e.Uri.StartsWith("blob:", StringComparison.OrdinalIgnoreCase) &&
                        !e.Uri.StartsWith("data:", StringComparison.OrdinalIgnoreCase))
                        e.Cancel = true;
                };
                // Save buttons: straight into Documents\Lecture Cam Plus Ultra\(sub-folder) (Saving.cs).
                core.DownloadStarting += OnDownloadStarting;
                core.WebMessageReceived += OnWebMessage;
                core.DocumentTitleChanged += (s, e) => { Text = string.IsNullOrEmpty(core.DocumentTitle) ? "Lecture Cam Plus Ultra" : core.DocumentTitle; };

                core.Navigate("https://" + Host + "/index.html");
            }
            catch (WebView2RuntimeNotFoundException)
            {
                MessageBox.Show(this,
                    "Lecture Cam Plus Ultra needs the Microsoft WebView2 Runtime. It is built into Windows 11 and most Windows 10 PCs, but it is missing here.\n\n" +
                    "Install the free \"Microsoft Edge WebView2 Runtime\" (Evergreen) from Microsoft's website once, then open Lecture Cam Plus Ultra again.",
                    "Lecture Cam Plus Ultra", MessageBoxButtons.OK, MessageBoxIcon.Warning);
                closeConfirmed = true;
                Close();
            }
            catch (Exception ex)
            {
                MessageBox.Show(this, "Lecture Cam Plus Ultra couldn't start:\n\n" + ex.Message, "Lecture Cam Plus Ultra", MessageBoxButtons.OK, MessageBoxIcon.Error);
                closeConfirmed = true;
                Close();
            }
        }

        /// <summary>Copy a resource packed in the .exe to disk. Returns true if the file is there afterwards.</summary>
        private static bool WriteResource(string name, string path, bool overwrite)
        {
            byte[] bytes = Program.ReadResource(name);
            if (bytes == null) return File.Exists(path);
            try
            {
                if (!overwrite && File.Exists(path) && new FileInfo(path).Length == bytes.Length) return true;
                File.WriteAllBytes(path, bytes);
                return true;
            }
            catch
            {
                return File.Exists(path);   // e.g. the loader is in use by another open window
            }
        }

        /// <summary>Messages from the page: "hotkey:want" when a recording starts, "hotkey:release" when it ends.</summary>
        private void OnWebMessage(object sender, CoreWebView2WebMessageReceivedEventArgs e)
        {
            string msg;
            try { msg = e.TryGetWebMessageAsString(); } catch { return; }
            if (msg.StartsWith("ff:")) { OnFfMessage(msg, e); return; }   // the ffmpeg engine (Ffmpeg.cs), which needs the files passed with the message
            if (msg == "hotkey:want")
            {
                if (!hotkeyOn) hotkeyOn = RegisterHotKey(Handle, HOTKEY_ID, MOD_CONTROL | MOD_ALT | MOD_NOREPEAT, (uint)Keys.B);
                try { web.CoreWebView2.PostWebMessageAsString(hotkeyOn ? "hotkey:on" : "hotkey:off"); } catch { }
            }
            else if (msg == "disk?")
            {
                // free space on the drive that holds Documents (where recordings are saved)
                try
                {
                    string root = Path.GetPathRoot(Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments));
                    var d = new DriveInfo(root);
                    web.CoreWebView2.PostWebMessageAsString("disk:" + d.AvailableFreeSpace + ":" + root.TrimEnd('\\'));
                }
                catch { }
            }
            else if (msg.StartsWith("stt:")) OnSpeechMessage(msg);
            else if (msg.StartsWith("tr:")) OnTranslateMessage(msg);
            else if (msg.StartsWith("ocr:")) OnOcrMessage(msg);
            else if (msg.StartsWith("ai:")) OnAiMessage(msg);
            else if (msg.StartsWith("loop:")) OnLoopMessage(msg);
            else if (msg.StartsWith("upd:")) OnUpdMessage(msg);   // updates (Updater.cs)   // the computer's sound straight from Windows (Loopback.cs)
            else if (msg.StartsWith("dl:") || msg.StartsWith("fs:") || msg.StartsWith("folder:") || msg.StartsWith("file:")) OnSaveMessage(msg);
            else if (msg == "hotkey:release")
            {
                if (hotkeyOn) UnregisterHotKey(Handle, HOTKEY_ID);
                hotkeyOn = false;
            }
        }

        protected override void WndProc(ref Message m)
        {
            if (m.Msg == WM_HOTKEY && m.WParam.ToInt32() == HOTKEY_ID)
            {
                try { web.CoreWebView2?.PostWebMessageAsString("bookmark"); } catch { }
                return;
            }
            base.WndProc(ref m);
        }

        protected override void OnHandleDestroyed(EventArgs e)
        {
            if (hotkeyOn) UnregisterHotKey(Handle, HOTKEY_ID);
            hotkeyOn = false;
            base.OnHandleDestroyed(e);
        }

        private async void OnFormClosing(object sender, FormClosingEventArgs e)
        {
            if (closeConfirmed || web.CoreWebView2 == null) return;
            e.Cancel = true;
            string busy = "false";
            try { busy = await web.CoreWebView2.ExecuteScriptAsync("window.__busy ? window.__busy() : false"); } catch { }
            if (busy == "true")
            {
                DialogResult r = MessageBox.Show(this,
                    "A recording or conversion is still running, or some finished videos haven't been saved yet (they have a Save button in the Queue). If you close now, they will be lost.\n\nClose anyway?",
                    "Lecture Cam Plus Ultra", MessageBoxButtons.YesNo, MessageBoxIcon.Warning, MessageBoxDefaultButton.Button2);
                if (r != DialogResult.Yes) return;
            }
            closeConfirmed = true;
            Close();
        }
    }
}

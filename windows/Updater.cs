using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.IO.Compression;
using System.Net;
using System.Net.Http;
using System.Reflection;
using System.Threading;
using System.Web.Script.Serialization;
using System.Windows.Forms;

namespace LectureCam
{
    /// <summary>
    /// Updates from this project's GitHub releases (github.com/huanglee26/LecCamPlusUltra-RT), for this same edition:
    /// the light app (one .exe) or "LCPUltra + Whisper model" (a .zip with the whisper and ai folders).
    /// Each release has a small build-EDITION.json per build (version, commit, file), so a newer build of the same
    /// edition is found exactly, test builds (pre-releases) included when asked for.
    /// Installing: download, then put each file in place. A file in use (the running .exe, its DLLs) can't be
    /// overwritten but can be renamed, so it's renamed to .old and removed the next time the app starts. Then the app restarts.
    ///
    /// Page → host:  upd:hello   upd:check:TEST(0|1):VERSION   upd:install   upd:cancel   upd:page (opens the releases page)
    /// Host → page:  upd:info:EDITION:COMMIT   upd:none   upd:avail:JSON   upd:prog:PERCENT   upd:inst   upd:restart   upd:err:MESSAGE
    /// </summary>
    public partial class MainForm
    {
        private const string UpdRepo = "huanglee26/LecCamPlusUltra-RT";
        private string updUrl, updFile;
        private long updSize;
        private CancellationTokenSource updCts;

        private static string AppDir => AppDomain.CurrentDomain.BaseDirectory;
        private static bool IsWhisperEdition => Directory.Exists(Path.Combine(AppDir, "whisper"));
        private static string Edition => IsWhisperEdition ? "windows-whisper" : "windows";

        /// <summary>The commit this build was made from (set by GitHub when it builds), or "dev".</summary>
        private static string Commit
        {
            get
            {
                foreach (var a in Assembly.GetExecutingAssembly().GetCustomAttributes<AssemblyMetadataAttribute>())
                    if (a.Key == "Commit" && !string.IsNullOrWhiteSpace(a.Value)) return a.Value.Trim();
                return "dev";
            }
        }

        private void OnUpdMessage(string msg)
        {
            if (msg == "upd:hello") SttPost("upd:info:" + Edition + ":" + Commit);
            else if (msg.StartsWith("upd:check:"))
            {
                string[] p = msg.Split(new[] { ':' }, 4);
                bool test = p.Length > 2 && p[2] == "1";
                string ver = p.Length > 3 ? p[3] : "";
                new Thread(() => UpdCheck(test, ver)) { IsBackground = true }.Start();
            }
            else if (msg == "upd:install") { if (updCts == null) new Thread(UpdInstall) { IsBackground = true }.Start(); }
            else if (msg == "upd:cancel") updCts?.Cancel();
            else if (msg == "upd:page") { try { Process.Start(new ProcessStartInfo("https://github.com/" + UpdRepo + "/releases") { UseShellExecute = true }); } catch { } }
        }

        private static HttpClient UpdHttp(TimeSpan timeout)
        {
            ServicePointManager.SecurityProtocol |= SecurityProtocolType.Tls12;
            var http = new HttpClient { Timeout = timeout };
            http.DefaultRequestHeaders.UserAgent.ParseAdd("LectureCamPlusUltra-updater");
            return http;
        }

        private static Dictionary<string, object> Obj(object o) => o as Dictionary<string, object>;
        private static string Str(Dictionary<string, object> d, string k) => d != null && d.TryGetValue(k, out object v) && v != null ? v.ToString() : "";

        private void UpdCheck(bool test, string localVer)
        {
            try
            {
                var js = new JavaScriptSerializer { MaxJsonLength = int.MaxValue };
                using (var http = UpdHttp(TimeSpan.FromSeconds(30)))
                {
                    var rels = js.DeserializeObject(http.GetStringAsync("https://api.github.com/repos/" + UpdRepo + "/releases?per_page=15").Result) as object[];
                    if (rels == null) throw new Exception("GitHub didn't answer as expected");
                    foreach (object ro in rels)
                    {
                        var r = Obj(ro);
                        if (r == null || Str(r, "draft") == "True") continue;
                        bool pre = Str(r, "prerelease") == "True";
                        if (pre && !test) continue;
                        var assets = r.TryGetValue("assets", out object ao) ? ao as object[] : null;
                        if (assets == null) continue;
                        Dictionary<string, object> info = null;
                        foreach (object a in assets) if (Str(Obj(a), "name") == "build-" + Edition + ".json") info = Obj(a);
                        if (info == null) continue;   // this release has no build of this edition (yet)

                        var b = Obj(js.DeserializeObject(http.GetStringAsync(Str(info, "browser_download_url")).Result));
                        string ver = Str(b, "version"), commit = Str(b, "commit"), file = Str(b, "file");
                        Dictionary<string, object> asset = null;
                        foreach (object a in assets) if (Str(Obj(a), "name") == file) asset = Obj(a);
                        if (asset == null) continue;

                        int cmp = CompareVersions(ver, localVer);
                        if (commit == Commit || cmp < 0 || (cmp == 0 && Commit == "dev")) { SttPost("upd:none"); return; }
                        updUrl = Str(asset, "browser_download_url");
                        updFile = file;
                        long.TryParse(Str(asset, "size"), out updSize);
                        SttPost("upd:avail:" + js.Serialize(new Dictionary<string, object>
                        {
                            ["version"] = ver, ["name"] = Str(r, "name"), ["notes"] = Str(r, "body"), ["url"] = Str(r, "html_url"),
                            ["size"] = updSize, ["test"] = pre, ["commit"] = commit,
                        }));
                        return;
                    }
                    SttPost("upd:none");
                }
            }
            catch (Exception ex) { SttPost("upd:err:Couldn't check for updates: " + Inner(ex)); }
        }

        /// <summary>1 if a is newer than b, -1 if older, 0 if the same ("v1.9.3" style; anything unreadable counts as 0.0.0).</summary>
        private static int CompareVersions(string a, string b)
        {
            int[] pa = Parts(a), pb = Parts(b);
            for (int i = 0; i < 3; i++) if (pa[i] != pb[i]) return pa[i] > pb[i] ? 1 : -1;
            return 0;
        }

        private static int[] Parts(string v)
        {
            var r = new int[3];
            string[] s = (v ?? "").TrimStart('v', 'V').Split('-')[0].Split('.');
            for (int i = 0; i < 3 && i < s.Length; i++) int.TryParse(s[i], out r[i]);
            return r;
        }

        private static string Inner(Exception ex)
        {
            while (ex is AggregateException && ex.InnerException != null) ex = ex.InnerException;
            while (ex.InnerException != null && ex is HttpRequestException) ex = ex.InnerException;
            return ex.Message;
        }

        private void UpdInstall()
        {
            var cts = updCts = new CancellationTokenSource();
            string tmp = Path.Combine(Path.GetTempPath(), "LectureCamPlusUltra-update");
            try
            {
                if (string.IsNullOrEmpty(updUrl)) throw new Exception("check for updates first");
                // the app's folder must be changeable (not, say, Program Files without admin rights)
                string probe = Path.Combine(AppDir, ".update-check");
                try { File.WriteAllText(probe, "ok"); File.Delete(probe); }
                catch { throw new Exception("this folder can't be changed by the app (" + AppDir.TrimEnd('\\') + "). Download the update from the release page instead, or move the app to a folder of your own, such as Documents."); }

                Directory.CreateDirectory(tmp);
                string dl = Path.Combine(tmp, Path.GetFileName(updFile));
                using (var http = UpdHttp(Timeout.InfiniteTimeSpan))
                using (var res = http.GetAsync(updUrl, HttpCompletionOption.ResponseHeadersRead, cts.Token).Result)
                {
                    res.EnsureSuccessStatusCode();
                    long total = res.Content.Headers.ContentLength ?? updSize, got = 0;
                    int last = -1;
                    using (var src = res.Content.ReadAsStreamAsync().Result)
                    using (var dst = new FileStream(dl, FileMode.Create, FileAccess.Write))
                    {
                        var buf = new byte[1 << 20];
                        int n;
                        while ((n = src.Read(buf, 0, buf.Length)) > 0)
                        {
                            if (cts.IsCancellationRequested) throw new OperationCanceledException();
                            dst.Write(buf, 0, n);
                            got += n;
                            int pc = total > 0 ? (int)(got * 100 / total) : 0;
                            if (pc != last) { last = pc; SttPost("upd:prog:" + pc); }
                        }
                    }
                    if (updSize > 0 && new FileInfo(dl).Length != updSize) throw new Exception("the download stopped early; try again");
                }

                SttPost("upd:inst");
                try { StopAi(); } catch { }
                if (dl.EndsWith(".zip", StringComparison.OrdinalIgnoreCase))
                {
                    string root = Path.GetFullPath(AppDir);
                    using (var z = ZipFile.OpenRead(dl))
                        foreach (var e in z.Entries)
                        {
                            string target = Path.GetFullPath(Path.Combine(root, e.FullName));
                            if (!target.StartsWith(root, StringComparison.OrdinalIgnoreCase)) continue;   // never outside the app's folder
                            if (e.FullName.EndsWith("/") || e.FullName.EndsWith("\\")) { Directory.CreateDirectory(target); continue; }
                            Directory.CreateDirectory(Path.GetDirectoryName(target));
                            PutInPlace(target, s => { using (var es = e.Open()) es.CopyTo(s); });
                        }
                }
                else
                {
                    using (var f = File.OpenRead(dl))
                    {
                        var mz = new byte[2];
                        if (f.Read(mz, 0, 2) != 2 || mz[0] != 'M' || mz[1] != 'Z') throw new Exception("the download isn't a Windows app");
                    }
                    PutInPlace(Application.ExecutablePath, s => { using (var f = File.OpenRead(dl)) f.CopyTo(s); });
                }
                try { Directory.Delete(tmp, true); } catch { }

                SttPost("upd:restart");
                BeginInvoke((Action)(() =>
                {
                    // start the new version a moment after this one has closed
                    var psi = new ProcessStartInfo("cmd.exe", "/c ping 127.0.0.1 -n 3 > nul & start \"\" \"" + Application.ExecutablePath + "\"")
                    { CreateNoWindow = true, UseShellExecute = false, WindowStyle = ProcessWindowStyle.Hidden };
                    Process.Start(psi);
                    Close();
                }));
            }
            catch (Exception ex)
            {
                string m = ex is OperationCanceledException || cts.IsCancellationRequested ? "Stopped. Nothing was changed." : Inner(ex);
                SttPost("upd:err:" + m);
            }
            finally { updCts = null; }
        }

        /// <summary>Files renamed out of the way during an update, removed at the next start (listed in this file).</summary>
        private static string CleanupList => Application.ExecutablePath + ".cleanup";

        /// <summary>Writes a file next to its target, then swaps it in; a file in use is renamed to .old first.</summary>
        private static void PutInPlace(string target, Action<Stream> write)
        {
            string fresh = target + ".new";
            using (var s = new FileStream(fresh, FileMode.Create, FileAccess.Write)) write(s);
            if (File.Exists(target))
            {
                try { File.Delete(target); }
                catch
                {
                    string old = target + ".old";
                    try { if (File.Exists(old)) File.Delete(old); } catch { old = target + "." + DateTime.Now.Ticks + ".old"; }
                    File.Move(target, old);
                    try { File.AppendAllText(CleanupList, old + Environment.NewLine); } catch { }
                }
            }
            File.Move(fresh, target);
        }

        /// <summary>At start: removes the .old files an update left behind (they were in use then).</summary>
        private static void CleanAfterUpdate()
        {
            new Thread(() =>
            {
                // only the files the update itself moved aside (the app may sit in a busy folder such as Downloads)
                try
                {
                    if (!File.Exists(CleanupList)) return;
                    Thread.Sleep(3000);   // the old copy may still be closing
                    bool left = false;
                    foreach (string f in File.ReadAllLines(CleanupList))
                        if (f.EndsWith(".old", StringComparison.OrdinalIgnoreCase) && File.Exists(f))
                            try { File.Delete(f); } catch { left = true; }
                    if (!left) File.Delete(CleanupList);
                }
                catch { }
            }) { IsBackground = true }.Start();
        }
    }
}

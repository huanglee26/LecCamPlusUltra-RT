using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Text;
using Microsoft.Web.WebView2.Core;

namespace LectureCam
{
    /// <summary>
    /// One main folder for everything: Documents\Lecture Cam Plus Ultra, with a sub-folder per kind of file
    /// (Recordings, Videos, Audio, Pictures, PDFs, Transcripts). Save buttons in the page go straight there,
    /// without a dialog.
    ///
    /// Page → host:  dl:next:ID:FOLDER (the next download goes in FOLDER)   dl:sort:0|1   dl:subject:NAME (new files go in a
    /// sub-folder for that subject inside each type folder, e.g. Videos\Pharmacology; empty: none)
    ///               fs:rename:ID:PATH|NEWNAME   folder:open:[FOLDER]   folder:show:PATH
    /// Host → page:  dl:ack:ID   dl:start:ID:PATH   dl:done:ID:PATH   dl:fail:ID:MESSAGE
    ///               fs:renamed:ID:PATH   fs:err:ID:MESSAGE
    /// </summary>
    public partial class MainForm
    {
        private static readonly string[] SubFolders = { "Recordings", "Videos", "Audio", "Pictures", "PDFs", "Transcripts" };
        private static string MainFolder => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments), "Lecture Cam Plus Ultra");
        private bool sortFolders = true;
        private string nextDlId, nextDlFolder;
        private readonly HashSet<string> reserved = new HashSet<string>(StringComparer.OrdinalIgnoreCase);

        private void SavePost(string s)
        {
            try { web.CoreWebView2?.PostWebMessageAsString(s); } catch { }
        }

        /// <summary>The folder for a file of this name, e.g. ...\Lecture Cam Plus Ultra\Videos (made if missing).</summary>
        private string FolderFor(string sub, string fileName)
        {
            if (Array.IndexOf(SubFolders, sub) < 0) sub = SubFor(fileName);
            string dir = sortFolders ? Path.Combine(MainFolder, sub) : MainFolder;
            if (subjectFolder.Length > 0) dir = Path.Combine(dir, subjectFolder);   // the subject chosen now (Record › Subject)
            Directory.CreateDirectory(dir);
            return dir;
        }

        private string subjectFolder = "";

        /// <summary>A subject's folder name: no characters Windows doesn't allow, at most 40 long; "" for none.</summary>
        private static string CleanSubject(string s)
        {
            var sb = new StringBuilder();
            foreach (char c in s ?? "") sb.Append(Array.IndexOf(Path.GetInvalidFileNameChars(), c) >= 0 ? ' ' : c);
            string t = System.Text.RegularExpressions.Regex.Replace(sb.ToString(), @"\s+", " ").Trim().TrimEnd('.');
            return t.Length > 40 ? t.Substring(0, 40).Trim() : t;
        }

        private static string SubFor(string name)
        {
            string n = (name ?? "").ToLowerInvariant(), ext = Path.GetExtension(n);
            if (ext == ".pdf") return "PDFs";
            if (ext == ".jpg" || ext == ".jpeg" || ext == ".png" || ext == ".zip") return "Pictures";
            if (n.EndsWith(" notes.txt")) return "Recordings";
            if (ext == ".txt" || ext == ".srt" || ext == ".ass" || ext == ".vtt") return "Transcripts";
            if (ext == ".m4a" || ext == ".mp3" || ext == ".wav" || ext == ".weba" || ext == ".ogg" || ext == ".opus" || ext == ".aac" || ext == ".flac") return "Audio";
            return "Videos";
        }

        /// <summary>name.mp4, name (2).mp4, name (3).mp4 … whichever is free (also not being saved right now).</summary>
        private string FreePath(string dir, string name)
        {
            string b = Path.GetFileNameWithoutExtension(name), ext = Path.GetExtension(name);
            for (int i = 1; i < 1000; i++)
            {
                string p = Path.Combine(dir, i == 1 ? name : b + " (" + i + ")" + ext);
                if (!File.Exists(p) && !reserved.Contains(p)) return p;
            }
            return Path.Combine(dir, b + " " + DateTime.Now.Ticks + ext);
        }

        // files the page may open with their app, or rewrite (transcripts and subtitles only)
        private static readonly string[] OpenExts = { ".mp4", ".m4v", ".mov", ".mkv", ".webm", ".m4a", ".mp3", ".wav", ".ogg", ".opus", ".aac",
            ".pdf", ".jpg", ".jpeg", ".png", ".zip", ".txt", ".srt", ".vtt", ".ass", ".ssa" };
        private static readonly string[] TextExts = { ".txt", ".srt", ".vtt", ".ass", ".ssa" };
        private static bool HasExt(string f, string[] exts) { return Array.IndexOf(exts, Path.GetExtension(f).ToLowerInvariant()) >= 0; }

        /// <summary>A path inside the main folder, or null (the page can only touch its own files).</summary>
        private static string Inside(string path)
        {
            try
            {
                string full = Path.GetFullPath(path), root = Path.GetFullPath(MainFolder) + Path.DirectorySeparatorChar;
                return full.StartsWith(root, StringComparison.OrdinalIgnoreCase) ? full : null;
            }
            catch { return null; }
        }

        private void OnSaveMessage(string msg)
        {
            string[] p = msg.Split(new[] { ':' }, 4);
            try
            {
                if (msg.StartsWith("dl:next:") && p.Length >= 4) { nextDlId = p[2]; nextDlFolder = p[3]; SavePost("dl:ack:" + p[2]); }
                else if (msg.StartsWith("dl:sort:")) sortFolders = msg != "dl:sort:0";
                else if (msg.StartsWith("dl:subject:")) subjectFolder = CleanSubject(msg.Substring(11));
                else if (msg.StartsWith("folder:open"))
                {
                    string sub = msg.Length > 12 ? msg.Substring(12) : "";
                    string dir = Array.IndexOf(SubFolders, sub) >= 0 ? Path.Combine(MainFolder, sub) : MainFolder;
                    Directory.CreateDirectory(dir);
                    Process.Start("explorer.exe", "\"" + dir + "\"");
                }
                else if (msg == "lib:list?") SavePost("lib:list:" + LibraryJson());
                else if (msg.StartsWith("fs:write:") && p.Length >= 4)
                {
                    int bar = p[3].LastIndexOf('|');
                    string f = Inside(p[3].Substring(0, Math.Max(0, bar)));
                    if (f == null || !HasExt(f, TextExts)) { SavePost("fs:err:" + p[2] + ":that file can't be changed"); return; }
                    File.WriteAllBytes(f, Convert.FromBase64String(p[3].Substring(bar + 1)));
                    SavePost("fs:renamed:" + p[2] + ":" + f);
                }
                else if (msg.StartsWith("fs:delete:") && p.Length >= 4)
                {
                    string f = Inside(p[3]);
                    if (f == null || !File.Exists(f)) { SavePost("fs:err:" + p[2] + ":the file wasn't found"); return; }
                    File.Delete(f);
                    SavePost("fs:renamed:" + p[2] + ":" + f);
                }
                else if (msg.StartsWith("file:open:"))
                {
                    string f = Inside(msg.Substring(10));
                    if (f != null && File.Exists(f) && HasExt(f, OpenExts)) Process.Start(new ProcessStartInfo(f) { UseShellExecute = true });
                    else if (f != null && File.Exists(f)) Process.Start("explorer.exe", "/select,\"" + f + "\"");   // anything else: show it, don't run it
                }
                else if (msg.StartsWith("folder:show:"))
                {
                    string f = Inside(msg.Substring(12));
                    if (f != null && File.Exists(f)) Process.Start("explorer.exe", "/select,\"" + f + "\"");
                    else if (f != null) Process.Start("explorer.exe", "\"" + Path.GetDirectoryName(f) + "\"");
                }
                else if (msg.StartsWith("fs:rename:") && p.Length >= 4)
                {
                    int bar = p[3].LastIndexOf('|');
                    string from = Inside(p[3].Substring(0, Math.Max(0, bar))), name = Path.GetFileName(p[3].Substring(bar + 1));
                    if (from == null || string.IsNullOrWhiteSpace(name) || name.IndexOfAny(Path.GetInvalidFileNameChars()) >= 0) { SavePost("fs:err:" + p[2] + ":that name can't be used"); return; }
                    string to = Path.Combine(Path.GetDirectoryName(from), name);
                    if (string.Equals(to, from, StringComparison.OrdinalIgnoreCase)) { SavePost("fs:renamed:" + p[2] + ":" + to); return; }
                    to = FreePath(Path.GetDirectoryName(from), name);
                    File.Move(from, to);
                    SavePost("fs:renamed:" + p[2] + ":" + to);
                }
            }
            catch (Exception ex)
            {
                if (p.Length > 2 && msg.StartsWith("fs:")) SavePost("fs:err:" + p[2] + ":" + ex.Message);
            }
        }

        /// <summary>The files in the main folder and its sub-folders, for the Library: [{"p":"Videos/a.mp4","s":size,"t":ms,"f":"full path"}].</summary>
        private string LibraryJson()
        {
            var parts = new List<string>();
            try
            {
                string root = MainFolder;
                Directory.CreateDirectory(root);
                var dirs = new List<string> { root };
                foreach (string sub in SubFolders) { string d = Path.Combine(root, sub); if (Directory.Exists(d)) dirs.Add(d); }
                foreach (string d in dirs.ToArray())   // subject folders: one level inside each type folder (or inside the main folder when not sorting)
                    foreach (string sd in Directory.GetDirectories(d))
                        if (d != root || Array.IndexOf(SubFolders, Path.GetFileName(sd)) < 0) dirs.Add(sd);
                foreach (string d in dirs)
                    foreach (string f in Directory.GetFiles(d))
                    {
                        var fi = new FileInfo(f);
                        if (fi.Name.EndsWith(".crdownload", StringComparison.OrdinalIgnoreCase) || reserved.Contains(f)) continue;
                        string rel = f.Substring(root.Length).TrimStart('\\').Replace('\\', '/');
                        long ms = (long)(fi.LastWriteTimeUtc - new DateTime(1970, 1, 1, 0, 0, 0, DateTimeKind.Utc)).TotalMilliseconds;
                        parts.Add("{\"p\":" + Js(rel) + ",\"s\":" + fi.Length + ",\"t\":" + ms + ",\"f\":" + Js(f) + "}");
                    }
            }
            catch { }
            return "[" + string.Join(",", parts) + "]";
        }

        private static string Js(string s) => "\"" + (s ?? "").Replace("\\", "\\\\").Replace("\"", "\\\"") + "\"";

        /// <summary>Every download from the page: straight into the main folder, no dialog, no download pop-up.</summary>
        private void OnDownloadStarting(object sender, CoreWebView2DownloadStartingEventArgs e)
        {
            string id = nextDlId ?? "0", sub = nextDlFolder;
            nextDlId = null; nextDlFolder = null;
            string name = Path.GetFileName(e.ResultFilePath);
            string path;
            try { path = FreePath(FolderFor(sub, name), CleanSuggested(name)); }
            catch (Exception ex) { e.Cancel = true; SavePost("dl:fail:" + id + ":" + ex.Message); return; }
            reserved.Add(path);
            e.ResultFilePath = path;
            e.Handled = true;   // no download pop-up: the file just appears in the folder
            SavePost("dl:start:" + id + ":" + path);
            CoreWebView2DownloadOperation op = e.DownloadOperation;
            op.StateChanged += (s, a) =>
            {
                if (op.State == CoreWebView2DownloadState.InProgress) return;
                reserved.Remove(path);
                if (op.State == CoreWebView2DownloadState.Completed) SavePost("dl:done:" + id + ":" + path);
                else SavePost("dl:fail:" + id + ":" + op.InterruptReason);
            };
        }

        /// <summary>Undo the " (1)" WebView2 adds for clashes in the Downloads folder; our own numbering is used instead.</summary>
        private static string CleanSuggested(string name)
        {
            // a subtitle file must keep its own extension (never "x.srt.txt")
            var sub = System.Text.RegularExpressions.Regex.Match(name, @"^(.*\.(srt|ass|ssa|vtt))\.txt$", System.Text.RegularExpressions.RegexOptions.IgnoreCase);
            if (sub.Success) name = sub.Groups[1].Value;
            string b = Path.GetFileNameWithoutExtension(name), ext = Path.GetExtension(name);
            var m = System.Text.RegularExpressions.Regex.Match(b, @"^(.*) \(\d+\)$");
            if (m.Success && m.Groups[1].Value.Length > 0) b = m.Groups[1].Value;
            return string.IsNullOrWhiteSpace(b) ? "file" + ext : b + ext;
        }
    }
}

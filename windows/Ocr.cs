using System;
using System.Text;
using System.Threading.Tasks;
using Windows.Graphics.Imaging;
using Windows.Media.Ocr;
using Windows.Storage.Streams;

namespace LectureCam
{
    /// <summary>
    /// Reads the text on slide pictures with Windows' own text recognition (Windows.Media.Ocr), offline, so their names and
    /// terms can be given to Whisper as words to expect. Uses the PC's display languages.
    /// Message: ocr:img:ID:BASE64 (JPEG or PNG)  →  ocr:text:ID:BASE64(UTF-8)  or  ocr:none:ID (no text recognition here).
    /// PDFs (for study notes from slides): ocr:pdf:ID:BASE64  →  ocr:page:ID:I:N:BASE64(UTF-8) for each page, then ocr:done:ID:N
    /// (or ocr:none:ID). Each page is drawn by Windows (Windows.Data.Pdf) and read like a picture.
    /// </summary>
    public partial class MainForm
    {
        private OcrEngine ocrEngine;
        private bool ocrTried;

        private void OnOcrMessage(string msg)
        {
            string[] p = msg.Split(new[] { ':' }, 4);
            if (p.Length < 4) return;
            if (p[1] == "pdf") { OcrPdf(p[2], p[3]); return; }
            if (p[1] != "img") return;
            string id = p[2], data = p[3];
            Task.Run(async () =>
            {
                try
                {
                    if (!ocrTried) { ocrTried = true; ocrEngine = OcrEngine.TryCreateFromUserProfileLanguages(); }
                    if (ocrEngine == null) { SttPost("ocr:none:" + id); return; }
                    byte[] img = Convert.FromBase64String(data);
                    using (var ms = new InMemoryRandomAccessStream())
                    {
                        using (var w = new DataWriter(ms))
                        {
                            w.WriteBytes(img);
                            await w.StoreAsync();
                            await w.FlushAsync();
                            w.DetachStream();
                        }
                        ms.Seek(0);
                        BitmapDecoder dec = await BitmapDecoder.CreateAsync(ms);
                        using (SoftwareBitmap bmp = await dec.GetSoftwareBitmapAsync(BitmapPixelFormat.Bgra8, BitmapAlphaMode.Premultiplied))
                        {
                            OcrResult res = await ocrEngine.RecognizeAsync(bmp);
                            SttPost("ocr:text:" + id + ":" + Convert.ToBase64String(Encoding.UTF8.GetBytes(res.Text ?? "")));
                        }
                    }
                }
                catch { SttPost("ocr:none:" + id); }
            });
        }

        private void OcrPdf(string id, string data)
        {
            Task.Run(async () =>
            {
                try
                {
                    if (!ocrTried) { ocrTried = true; ocrEngine = OcrEngine.TryCreateFromUserProfileLanguages(); }
                    if (ocrEngine == null) { SttPost("ocr:none:" + id); return; }
                    byte[] pdf = Convert.FromBase64String(data);
                    using (var ms = new InMemoryRandomAccessStream())
                    {
                        using (var w = new DataWriter(ms))
                        {
                            w.WriteBytes(pdf);
                            await w.StoreAsync();
                            await w.FlushAsync();
                            w.DetachStream();
                        }
                        ms.Seek(0);
                        var doc = await Windows.Data.Pdf.PdfDocument.LoadFromStreamAsync(ms);
                        uint n = doc.PageCount;
                        for (uint i = 0; i < n; i++)
                        {
                            string text = "";
                            try
                            {
                                using (var page = doc.GetPage(i))
                                using (var img = new InMemoryRandomAccessStream())
                                {
                                    var opt = new Windows.Data.Pdf.PdfPageRenderOptions();
                                    double pw = page.Size.Width, ph = page.Size.Height;
                                    double scale = Math.Min(2000.0 / Math.Max(1, Math.Max(pw, ph)), Math.Max(1.0, 1400.0 / Math.Max(1, Math.Min(pw, ph))));   // big enough to read, within what Windows' text recognition takes
                                    opt.DestinationWidth = (uint)Math.Max(1, Math.Round(pw * scale));
                                    opt.DestinationHeight = (uint)Math.Max(1, Math.Round(ph * scale));
                                    await page.RenderToStreamAsync(img, opt);
                                    img.Seek(0);
                                    BitmapDecoder dec = await BitmapDecoder.CreateAsync(img);
                                    using (SoftwareBitmap bmp = await dec.GetSoftwareBitmapAsync(BitmapPixelFormat.Bgra8, BitmapAlphaMode.Premultiplied))
                                    {
                                        OcrResult res = await ocrEngine.RecognizeAsync(bmp);
                                        text = res.Text ?? "";
                                    }
                                }
                            }
                            catch { }   // one page that can't be read doesn't stop the others
                            SttPost("ocr:page:" + id + ":" + i + ":" + n + ":" + Convert.ToBase64String(Encoding.UTF8.GetBytes(text)));
                        }
                        SttPost("ocr:done:" + id + ":" + n);
                    }
                }
                catch { SttPost("ocr:none:" + id); }
            });
        }
    }
}

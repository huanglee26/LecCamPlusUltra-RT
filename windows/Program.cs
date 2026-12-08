using System;
using System.IO;
using System.Reflection;
using System.Runtime.CompilerServices;
using System.Windows.Forms;

namespace LectureCam
{
    internal static class Program
    {
        [STAThread]
        private static void Main()
        {
            // The WebView2 libraries are stored inside this .exe; load them from there when needed.
            AppDomain.CurrentDomain.AssemblyResolve += LoadEmbeddedAssembly;
            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            Run();
        }

        // Kept separate so the WebView2 types are only touched after the resolver is in place.
        [MethodImpl(MethodImplOptions.NoInlining)]
        private static void Run()
        {
            Application.Run(new MainForm());
        }

        private static Assembly LoadEmbeddedAssembly(object sender, ResolveEventArgs e)
        {
            string file = new AssemblyName(e.Name).Name + ".dll";
            byte[] bytes = ReadResource(file);
            return bytes == null ? null : Assembly.Load(bytes);
        }

        internal static byte[] ReadResource(string name)
        {
            using (Stream s = Assembly.GetExecutingAssembly().GetManifestResourceStream(name))
            {
                if (s == null) return null;
                using (var ms = new MemoryStream())
                {
                    s.CopyTo(ms);
                    return ms.ToArray();
                }
            }
        }
    }
}

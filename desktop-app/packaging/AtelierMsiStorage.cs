using System;
using System.ComponentModel;
using System.Runtime.InteropServices;
using System.Text;

public static class AtelierMsiStorage
{
    private const uint TemplateProperty = 7;
    private const uint StringProperty = 30;
    private const int AssignRecord = 3;

    public static void EmbedJapaneseTransform(string package, string transform)
    {
        uint database;
        Check(MsiOpenDatabaseW(package, new IntPtr(1), out database), "Open MSI for changes");
        try
        {
            uint view;
            Check(MsiDatabaseOpenViewW(database, "SELECT `Name`, `Data` FROM `_Storages`", out view), "Open MSI storages");
            uint record = MsiCreateRecord(2);
            try
            {
                if (record == 0) throw new InvalidOperationException("Cannot allocate an MSI record.");
                Check(MsiViewExecute(view, 0), "Read MSI storages");
                Check(MsiRecordSetStringW(record, 1, "1041"), "Name Japanese transform");
                Check(MsiRecordSetStreamW(record, 2, transform), "Read Japanese transform");
                Check(MsiViewModify(view, AssignRecord, record), "Store Japanese transform");
            }
            finally
            {
                MsiCloseHandle(record);
                MsiCloseHandle(view);
            }

            uint summary;
            Check(MsiGetSummaryInformationW(database, null, 1, out summary), "Open MSI summary");
            try
            {
                var template = new StringBuilder(256);
                uint length = (uint)template.Capacity;
                Check(MsiSummaryInfoGetPropertyW(summary, TemplateProperty, IntPtr.Zero, IntPtr.Zero, IntPtr.Zero, template, ref length), "Read existing MSI languages");
                string platform = template.ToString().Split(';')[0];
                Check(MsiSummaryInfoSetPropertyW(summary, TemplateProperty, StringProperty, 0, IntPtr.Zero, platform + ";1033,1041"), "Declare English and Japanese MSI languages");
                Check(MsiSummaryInfoPersist(summary), "Save MSI language summary");
            }
            finally
            {
                MsiCloseHandle(summary);
            }

            Check(MsiDatabaseCommit(database), "Commit multilingual MSI");
        }
        finally
        {
            MsiCloseHandle(database);
        }
    }

    private static void Check(uint result, string operation)
    {
        if (result != 0)
            throw new Win32Exception((int)result, operation + " failed with Windows Installer error " + result + ".");
    }

    [DllImport("msi.dll", ExactSpelling = true, CharSet = CharSet.Unicode)]
    private static extern uint MsiOpenDatabaseW(string path, IntPtr mode, out uint database);

    [DllImport("msi.dll", ExactSpelling = true, CharSet = CharSet.Unicode)]
    private static extern uint MsiDatabaseOpenViewW(uint database, string query, out uint view);

    [DllImport("msi.dll", ExactSpelling = true)]
    private static extern uint MsiCreateRecord(uint fields);

    [DllImport("msi.dll", ExactSpelling = true)]
    private static extern uint MsiViewExecute(uint view, uint record);

    [DllImport("msi.dll", ExactSpelling = true, CharSet = CharSet.Unicode)]
    private static extern uint MsiRecordSetStringW(uint record, uint field, string value);

    [DllImport("msi.dll", ExactSpelling = true, CharSet = CharSet.Unicode)]
    private static extern uint MsiRecordSetStreamW(uint record, uint field, string path);

    [DllImport("msi.dll", ExactSpelling = true)]
    private static extern uint MsiViewModify(uint view, int mode, uint record);

    [DllImport("msi.dll", ExactSpelling = true, CharSet = CharSet.Unicode)]
    private static extern uint MsiGetSummaryInformationW(uint database, string path, uint updates, out uint summary);

    [DllImport("msi.dll", ExactSpelling = true, CharSet = CharSet.Unicode)]
    private static extern uint MsiSummaryInfoGetPropertyW(uint summary, uint property, IntPtr type, IntPtr number, IntPtr time, StringBuilder value, ref uint length);

    [DllImport("msi.dll", ExactSpelling = true, CharSet = CharSet.Unicode)]
    private static extern uint MsiSummaryInfoSetPropertyW(uint summary, uint property, uint type, int number, IntPtr time, string value);

    [DllImport("msi.dll", ExactSpelling = true)]
    private static extern uint MsiSummaryInfoPersist(uint summary);

    [DllImport("msi.dll", ExactSpelling = true)]
    private static extern uint MsiDatabaseCommit(uint database);

    [DllImport("msi.dll", ExactSpelling = true)]
    private static extern uint MsiCloseHandle(uint handle);
}

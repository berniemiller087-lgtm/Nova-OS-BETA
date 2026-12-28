/* GDI test program: fills its window with a known colour and leaves on Escape. */
#define UNICODE
#define _UNICODE
#include <windows.h>
#include <stdio.h>

#define NOVA_COLOR RGB(0x1E, 0x7A, 0x8C)

static void report(const char *text)
{
    FILE *file = fopen("C:\\nova-test.txt", "a");
    if (!file) return;
    fprintf(file, "%s %d-bit\n", text, (int)(sizeof(void *) * 8));
    fclose(file);
}

static LRESULT CALLBACK proc(HWND window, UINT message, WPARAM wparam, LPARAM lparam)
{
    switch (message) {
    case WM_PAINT: {
        PAINTSTRUCT paint;
        RECT rect;
        wchar_t text[64];
        HDC dc = BeginPaint(window, &paint);
        HBRUSH brush = CreateSolidBrush(NOVA_COLOR);
        GetClientRect(window, &rect);
        FillRect(dc, &rect, brush);
        DeleteObject(brush);
        SetTextColor(dc, RGB(255, 255, 255));
        SetBkMode(dc, TRANSPARENT);
        swprintf(text, 64, L"NOVA OS: Windows %d-bit", (int)(sizeof(void *) * 8));
        DrawTextW(dc, text, -1, &rect, DT_CENTER | DT_VCENTER | DT_SINGLELINE);
        EndPaint(window, &paint);
        report("painted");
        return 0;
    }
    case WM_LBUTTONDOWN:
        report("clicked");
        return 0;
    case WM_KEYDOWN:
        if (wparam == VK_ESCAPE) DestroyWindow(window);
        return 0;
    case WM_DESTROY:
        report("closed");
        PostQuitMessage(0);
        return 0;
    }
    return DefWindowProcW(window, message, wparam, lparam);
}

int WINAPI WinMain(HINSTANCE instance, HINSTANCE previous, LPSTR command, int show)
{
    WNDCLASSW cls = {0};
    MSG message;
    (void)previous; (void)command; (void)show;
    cls.lpfnWndProc = proc;
    cls.hInstance = instance;
    cls.hCursor = LoadCursorW(NULL, IDC_ARROW);
    cls.lpszClassName = L"NovaTest";
    RegisterClassW(&cls);
    if (!CreateWindowW(cls.lpszClassName, L"NOVA Test", WS_OVERLAPPEDWINDOW | WS_VISIBLE,
                       40, 40, 640, 400, NULL, NULL, instance, NULL)) return 2;
    while (GetMessageW(&message, NULL, 0, 0) > 0) {
        TranslateMessage(&message);
        DispatchMessageW(&message);
    }
    return (int)message.wParam;
}

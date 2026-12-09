/*
 * V0 自检程序：确认「从应用私有目录执行 ELF」这条路走不走得通。
 *
 * 编译方式（见 tools/build-probe.ps1）：用 NDK 的 clang 交叉编译成静态 arm64 可执行文件，
 * 放进 app/src/main/assets/probe/hello，由 App 在运行时释放到 filesDir/usr/bin 再 exec。
 */
#include <stdio.h>
#include <string.h>
#include <sys/utsname.h>
#include <unistd.h>
#include <stdlib.h>

int main(int argc, char **argv) {
    struct utsname u;
    if (uname(&u) != 0) {
        perror("uname");
        return 2;
    }
    printf("probe-ok\n");
    printf("machine=%s\n", u.machine);
    printf("sysname=%s\n", u.sysname);
    printf("release=%s\n", u.release);
    printf("uid=%d gid=%d pid=%d\n", (int)getuid(), (int)getgid(), (int)getpid());
    printf("cwd=%s\n", getcwd(NULL, 0) ? getcwd(NULL, 0) : "(null)");
    printf("argc=%d\n", argc);
    for (int i = 0; i < argc; i++) {
        printf("argv[%d]=%s\n", i, argv[i]);
    }
    const char *path = getenv("PATH");
    const char *prefix = getenv("PREFIX");
    printf("PATH=%s\n", path ? path : "(unset)");
    printf("PREFIX=%s\n", prefix ? prefix : "(unset)");
    fflush(stdout);
    return 0;
}

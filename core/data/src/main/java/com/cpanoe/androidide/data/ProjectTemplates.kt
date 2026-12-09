package com.cpanoe.androidide.data

import com.cpanoe.androidide.data.model.Project
import com.cpanoe.androidide.data.model.ProjectLanguage
import java.io.File

/**
 * 新建项目时写入的入门代码。保持最小：只生成一个能直接编译运行的入口文件。
 */
object ProjectTemplates {

    fun writeStarterFiles(dir: File, project: Project) {
        val source = File(dir, project.language.sourceFileName)
        source.writeText(templateFor(project.language, project.name))
    }

    fun templateFor(language: ProjectLanguage, projectName: String): String = when (language) {
        ProjectLanguage.JAVA -> """
            public class Main {
                public static void main(String[] args) {
                    System.out.println("Hello from $projectName (Java)");
                }
            }
        """.trimIndent()

        ProjectLanguage.C -> """
            #include <stdio.h>

            int main(void) {
                printf("Hello from $projectName (C)\n");
                return 0;
            }
        """.trimIndent()

        ProjectLanguage.CPP -> """
            #include <iostream>

            int main() {
                std::cout << "Hello from $projectName (C++)" << std::endl;
                return 0;
            }
        """.trimIndent()

        ProjectLanguage.PYTHON -> """
            def main():
                print("Hello from $projectName (Python)")


            if __name__ == "__main__":
                main()
        """.trimIndent()
    }
}

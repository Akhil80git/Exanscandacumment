import JSZip from 'jszip';
import workflowYaml from '../../.github/workflows/build-apk.yml?raw';

const rawModules = import.meta.glob('../../android-project/**/*', {
  query: '?raw',
  import: 'default',
  eager: true,
}) as Record<string, string>;

export interface RepoFile {
  path: string;
  content: string;
  language: string;
}

function detectLanguage(path: string): string {
  if (path.endsWith('.kt') || path.endsWith('.kts')) return 'kotlin';
  if (path.endsWith('.xml')) return 'xml';
  if (path.endsWith('.yml') || path.endsWith('.yaml')) return 'yaml';
  if (path.endsWith('.md')) return 'markdown';
  if (path.endsWith('.properties') || path.endsWith('.pro')) return 'properties';
  return 'text';
}

export function getAndroidRepoFiles(): RepoFile[] {
  const files: RepoFile[] = [
    {
      path: '.github/workflows/build-apk.yml',
      content: workflowYaml,
      language: 'yaml',
    },
  ];

  for (const [globPath, content] of Object.entries(rawModules)) {
    const cleanPath = globPath.replace(/^\.\.\/\.\.\//, '');
    files.push({
      path: cleanPath,
      content,
      language: detectLanguage(cleanPath),
    });
  }

  return files.sort((a, b) => {
    // Keep workflow & Kotlin sources at the top for easy scanning
    const rank = (p: string) =>
      p.startsWith('.github/') ? 0 : p.endsWith('.kt') ? 1 : p.endsWith('.kts') ? 2 : p.includes('AndroidManifest') ? 3 : 4;
    const ra = rank(a.path);
    const rb = rank(b.path);
    return ra !== rb ? ra - rb : a.path.localeCompare(b.path);
  });
}

export async function downloadAndroidProjectZip(): Promise<void> {
  const zip = new JSZip();
  const files = getAndroidRepoFiles();
  for (const f of files) {
    zip.file(f.path, f.content);
  }
  const blob = await zip.generateAsync({ type: 'blob' });
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = 'exam-studio-android-apk-project.zip';
  document.body.appendChild(a);
  a.click();
  document.body.removeChild(a);
  setTimeout(() => URL.revokeObjectURL(url), 2000);
}

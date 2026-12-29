#!/usr/bin/env bash
set -euo pipefail

cmake_file="vendor/ClashMetaForAndroid/core/src/main/cpp/CMakeLists.txt"
test -f "$cmake_file"

python3 - "$cmake_file" <<'PY'
from pathlib import Path
import sys

path = Path(sys.argv[1])
text = path.read_text()

old = '''# 获取分支名称
execute_process(
  COMMAND git submodule foreach git branch -r --contains ${COMMIT_HASH}
  WORKING_DIRECTORY ${CMAKE_CURRENT_SOURCE_DIR} 
  OUTPUT_VARIABLE CURRENT_BRANCH
)
string(REPLACE "\\n" ";" CURRENT_BRANCH "${CURRENT_BRANCH}")
list(GET CURRENT_BRANCH 1 CURRENT_BRANCH)
string (REGEX REPLACE "origin/" "" CURRENT_BRANCH ${CURRENT_BRANCH})
string (REGEX REPLACE "[\\n\\t\\r]" "" CURRENT_BRANCH ${CURRENT_BRANCH})
'''

new = '''# 获取分支名称。Detached submodule checkouts may not belong to a remote branch.
execute_process(
  COMMAND git submodule foreach git branch -r --contains ${COMMIT_HASH}
  WORKING_DIRECTORY ${CMAKE_CURRENT_SOURCE_DIR}
  OUTPUT_VARIABLE CURRENT_BRANCH
)
string(FIND "${CURRENT_BRANCH}" "origin/" BRANCH_FOUND)
if(BRANCH_FOUND EQUAL -1)
    set(CURRENT_BRANCH "detached")
else()
    string(REGEX MATCH "origin/[^ \\n\\r]+" CURRENT_BRANCH "${CURRENT_BRANCH}")
    string(REGEX REPLACE "^origin/" "" CURRENT_BRANCH "${CURRENT_BRANCH}")
    string(REGEX REPLACE "[\\n\\t\\r]" "" CURRENT_BRANCH "${CURRENT_BRANCH}")
endif()
'''

if old not in text:
    if 'Detached submodule checkouts may not belong to a remote branch.' in text:
        print("Upstream CMake detached-branch patch already applied")
        raise SystemExit(0)
    raise SystemExit("Expected upstream CMake branch-detection block was not found; refusing to patch an unknown version")

path.write_text(text.replace(old, new, 1))
print("Patched upstream CMake branch detection for detached submodule checkouts")
PY

cmake_minimum_required(VERSION 3.22)
project(m65kio VERSION 0.2.3 LANGUAGES CXX)

# The KIO worker plugin kio_m65 (C++, KF6) and the native library it loads, libm65fs.so (built by
# tools/build-native.sh into target/native). See PLAN.md.
#
#   tools/build-native.sh
#   cmake -B build -DCMAKE_INSTALL_PREFIX=$HOME/.local && cmake --build build && cmake --install build

find_package(ECM 6.0 REQUIRED NO_MODULE)
set(CMAKE_MODULE_PATH ${ECM_MODULE_PATH})
include(KDEInstallDirs)
include(KDECMakeSettings)
include(KDECompilerSettings NO_POLICY_SCOPE)

find_package(Qt6 6.5 REQUIRED COMPONENTS Core Widgets)
find_package(KF6 6.0 REQUIRED COMPONENTS KIO CoreAddons FileMetaData)

# jni.h: only the header (the VM comes from libm65fs.so, or libjvm.so via M65KIO_LIB, at run time)
find_path(JNI_INCLUDE_DIR jni.h
  HINTS $ENV{GRAALVM_HOME}/include $ENV{JAVA_HOME}/include
        $ENV{HOME}/.cache/m65fs/graalvm-community-openjdk-25.0.2+10.1/include /usr/lib/jvm/java/include
  REQUIRED)
find_path(JNI_MD_INCLUDE_DIR jni_md.h HINTS ${JNI_INCLUDE_DIR}/linux REQUIRED)

set(M65KIO_NATIVE_LIB "${CMAKE_SOURCE_DIR}/target/native/libm65fs.so"
  CACHE FILEPATH "libm65fs.so to install next to the worker (tools/build-native.sh)")
# next to the plugin, where it looks for it (jvm.cpp): kf6/kio/m65kio/libm65fs.so
set(M65KIO_LIB_DIR "${KDE_INSTALL_PLUGINDIR}/kf6/kio/m65kio")

kcoreaddons_add_plugin(kio_m65 SOURCES src/worker/worker.cpp src/worker/jvm.cpp
  INSTALL_NAMESPACE "kf6/kio")
target_include_directories(kio_m65 PRIVATE ${JNI_INCLUDE_DIR} ${JNI_MD_INCLUDE_DIR})
target_link_libraries(kio_m65 PRIVATE KF6::KIOCore Qt6::Core ${CMAKE_DL_LIBS})

if(EXISTS "${M65KIO_NATIVE_LIB}")
  install(FILES "${M65KIO_NATIVE_LIB}" DESTINATION "${M65KIO_LIB_DIR}")
else()
  message(WARNING "${M65KIO_NATIVE_LIB} not found (run tools/build-native.sh): not installed")
endif()

# Right-click "m65: Open disk image as folder" for disk images on m65: and local ones (Dolphin
# opens only local archives as folders on a click, and m65kio declares none). Service menus in
# user directories must be executable.
install(PROGRAMS src/worker/m65kio-open-image DESTINATION "${KDE_INSTALL_LIBEXECDIR}")
# "m65: Edit disk name and ID": the dialog (m65kio-image-folder.desktop)
add_executable(m65kio-header src/worker/header-dialog.cpp)
target_link_libraries(m65kio-header PRIVATE KF6::KIOCore Qt6::Widgets)
install(TARGETS m65kio-header DESTINATION "${KDE_INSTALL_LIBEXECDIR}")
# "m65: Reorder entries": the dialog (m65kio-reorder.desktop)
add_executable(m65kio-reorder src/worker/reorder-dialog.cpp)
target_link_libraries(m65kio-reorder PRIVATE KF6::KIOCore Qt6::Widgets)
install(TARGETS m65kio-reorder DESTINATION "${KDE_INSTALL_LIBEXECDIR}")
set(M65KIO_OPEN_IMAGE "${CMAKE_INSTALL_PREFIX}/${KDE_INSTALL_LIBEXECDIR}/m65kio-open-image")
# PC hard disk images (*.img, *.hdd)
foreach(PC hdd floppy)  # PC hard disk and floppy images (*.img, *.hdd)
  configure_file(src/worker/m65kio-open-${PC}.desktop.in m65kio-open-${PC}.desktop @ONLY)
  install(FILES "${CMAKE_CURRENT_BINARY_DIR}/m65kio-open-${PC}.desktop" DESTINATION "${KDE_INSTALL_DATADIR}/kio/servicemenus"
    PERMISSIONS OWNER_READ OWNER_WRITE OWNER_EXECUTE GROUP_READ GROUP_EXECUTE WORLD_READ WORLD_EXECUTE)  # (KDE runs only executable ones)
endforeach()
foreach(FORMAT d64 d71 d81 d80 d82)  # one entry per format, so the label names it
  configure_file(src/worker/m65kio-open-image.desktop.in m65kio-open-${FORMAT}.desktop @ONLY)
  install(FILES "${CMAKE_CURRENT_BINARY_DIR}/m65kio-open-${FORMAT}.desktop" DESTINATION "${KDE_INSTALL_DATADIR}/kio/servicemenus"
    PERMISSIONS OWNER_READ OWNER_WRITE OWNER_EXECUTE GROUP_READ GROUP_EXECUTE WORLD_READ WORLD_EXECUTE)
endforeach()

# Right-click "m65: Reorder entries" and "m65: Edit disk name and ID" inside opened disk images
# (folders of MIME type inode/x-cbm-directory on the card, any folder in local images)
set(M65KIO_REORDER "${CMAKE_INSTALL_PREFIX}/${KDE_INSTALL_LIBEXECDIR}/m65kio-reorder")
set(M65KIO_HEADER "${CMAKE_INSTALL_PREFIX}/${KDE_INSTALL_LIBEXECDIR}/m65kio-header")
foreach(MENU image-folder image-folder-local)
  configure_file(src/worker/m65kio-${MENU}.desktop.in m65kio-${MENU}.desktop @ONLY)
  install(FILES "${CMAKE_CURRENT_BINARY_DIR}/m65kio-${MENU}.desktop" DESTINATION "${KDE_INSTALL_DATADIR}/kio/servicemenus"
    PERMISSIONS OWNER_READ OWNER_WRITE OWNER_EXECUTE GROUP_READ GROUP_EXECUTE WORLD_READ WORLD_EXECUTE)
endforeach()

# Right-click "m65: Edit as BASIC text" on BASIC programs and "m65: Edit as PETSCII text" on SEQ
# files (Ops/View: FILE__BASIC__, FILE__TEXT__, FILE__TEXT_UPPER__).
install(PROGRAMS src/worker/m65kio-edit-as DESTINATION "${KDE_INSTALL_LIBEXECDIR}")
set(M65KIO_EDIT_AS "${CMAKE_INSTALL_PREFIX}/${KDE_INSTALL_LIBEXECDIR}/m65kio-edit-as")
foreach(MENU basic text)
  configure_file(src/worker/m65kio-edit-${MENU}.desktop.in m65kio-edit-${MENU}.desktop @ONLY)
  install(FILES "${CMAKE_CURRENT_BINARY_DIR}/m65kio-edit-${MENU}.desktop" DESTINATION "${KDE_INSTALL_DATADIR}/kio/servicemenus"
    PERMISSIONS OWNER_READ OWNER_WRITE OWNER_EXECUTE GROUP_READ GROUP_EXECUTE WORLD_READ WORLD_EXECUTE)
endforeach()

# Disk name | ID | DOS type and blocks free of local disk images in Dolphin's tooltips and
# Information panel (KFileMetaData extractor; images on the card: the worker)
add_library(kfilemetadata_m65kio_cbmdisk MODULE src/worker/cbm-extractor.cpp)
target_link_libraries(kfilemetadata_m65kio_cbmdisk PRIVATE KF6::FileMetaData)
install(TARGETS kfilemetadata_m65kio_cbmdisk DESTINATION "${KDE_INSTALL_PLUGINDIR}/kf6/kfilemetadata")

# Shorter MIME type names for disk images ("C1581 floppy image", Dolphin's Type column).
find_package(SharedMimeInfo REQUIRED)
install(FILES src/worker/m65kio-mime.xml DESTINATION "${KDE_INSTALL_MIMEDIR}")
# m65kio's own icons (any icon theme falls back to hicolor)
install(FILES src/worker/icons/application-x-mega65-rom.svg src/worker/icons/application-x-cbm-basic.svg
        DESTINATION "${KDE_INSTALL_ICONDIR}/hicolor/scalable/mimetypes")
update_xdg_mimetypes("${KDE_INSTALL_MIMEDIR}")

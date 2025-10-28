import 'dart:io';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:file_picker/file_picker.dart';

const _ch = MethodChannel('dynamic_wallpaper');

void main() => runApp(const MyApp());

class MyApp extends StatelessWidget {
  const MyApp({super.key});
  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: 'Live Wallpaper',
      theme: ThemeData(colorSchemeSeed: Colors.teal, useMaterial3: true),
      home: const HomePage(),
      debugShowCheckedModeBanner: false,
    );
  }
}

class HomePage extends StatefulWidget {
  const HomePage({super.key});
  @override
  State<HomePage> createState() => _HomePageState();
}

class _HomePageState extends State<HomePage> {
  String? _pickedPath; // may be content:// or file://
  String? _pickedType;

  static const _imageExts = [
    'png',
    'jpg',
    'jpeg',
    'webp',
    'bmp',
    'heic',
    'heif',
  ];
  static const _videoExts = [
    'mp4',
    'm4v',
    'mov',
    'webm',
    '3gp',
    'mkv',
  ];

  Future<void> _pickMedia() async {
    try {
      final res = await FilePicker.platform.pickFiles(
        type: FileType.custom,
        allowedExtensions: ['gif', ..._imageExts, ..._videoExts],
        withData: false,
      );
      if (res == null) return;
      final path = res.files.single.path;
      if (path == null) return;
      final ext = (res.files.single.extension ??
              (path.contains('.') ? path.substring(path.lastIndexOf('.') + 1) : ''))
          .toLowerCase();
      final type = _classifyExt(ext);
      if (type == null) {
        if (!mounted) return;
        ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(content: Text('Định dạng chưa được hỗ trợ')),
        );
        return;
      }
      // Gửi cho native: copy vào filesDir với metadata tương ứng
      await _ch.invokeMethod('saveMedia', {'path': path});
      if (!mounted) return;
      setState(() {
        _pickedPath = path;
        _pickedType = type;
      });
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('Đã lưu ${_typeLabel(type)} cho Live Wallpaper')),
      );
    } on PlatformException catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(
        context,
      ).showSnackBar(SnackBar(content: Text('Lỗi: ${e.message}')));
    }
  }

  String? _classifyExt(String ext) {
    final lower = ext.toLowerCase();
    if (lower == 'gif') return 'GIF';
    if (_imageExts.contains(lower)) return 'IMAGE';
    if (_videoExts.contains(lower)) return 'VIDEO';
    return null;
  }

  String _typeLabel(String type) {
    switch (type) {
      case 'GIF':
        return 'GIF';
      case 'IMAGE':
        return 'ảnh';
      case 'VIDEO':
        return 'video';
      default:
        return type;
    }
  }

  Future<void> _openPicker() async {
    try {
      await _ch.invokeMethod('openLiveWallpaperPicker');
    } on PlatformException catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('Không mở được picker: ${e.message}')),
      );
    }
  }

  Widget _buildPreview() {
    final path = _pickedPath;
    final type = _pickedType;
    if (path != null && File(path).existsSync()) {
      if (type == 'VIDEO') {
        return Container(
          color: Colors.black,
          child: const Center(
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                Icon(Icons.play_circle_outline, size: 56, color: Colors.white70),
                SizedBox(height: 8),
                Text(
                  'Video đã chọn',
                  style: TextStyle(color: Colors.white70),
                ),
              ],
            ),
          ),
        );
      }
      return Image.file(File(path), fit: BoxFit.cover);
    }
    return Image.asset('assets/default.gif', fit: BoxFit.cover);
  }

  @override
  Widget build(BuildContext context) {
    final preview = _buildPreview();

    return Scaffold(
      appBar: AppBar(title: const Text('Live Wallpaper')),
      body: SingleChildScrollView(
        child: Padding(
          padding: const EdgeInsets.all(16),
          child: Column(
            children: [
              AspectRatio(
                aspectRatio: 9 / 16,
                child: ClipRRect(
                  borderRadius: BorderRadius.circular(16),
                  child: Container(color: Colors.black12, child: preview),
                ),
              ),
              const SizedBox(height: 16),
              FilledButton.icon(
                onPressed: _pickMedia,
                icon: const Icon(Icons.image),
                label: const Text('Chọn ảnh / GIF / video'),
              ),
              const SizedBox(height: 12),
              OutlinedButton.icon(
                onPressed: _openPicker,
                icon: const Icon(Icons.wallpaper),
                label: const Text('Đặt làm Live Wallpaper'),
              ),
              const SizedBox(height: 12),
              const Text(
                'Tip: Media ngắn, chuẩn 1080p sẽ chạy mượt và tiết kiệm pin hơn.',
                style: TextStyle(fontSize: 12),
              ),
            ],
          ),
        ),
      ),
    );
  }
}

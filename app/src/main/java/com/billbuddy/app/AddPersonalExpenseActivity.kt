package com.billbuddy.app

import android.Manifest
import android.app.DatePickerDialog
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.MenuItem
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModelProvider
import com.billbuddy.app.databinding.ActivityAddPersonalExpenseBinding
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.*

class AddPersonalExpenseActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAddPersonalExpenseBinding
    private lateinit var viewModel: AddExpenseViewModel
    private var currentPhotoPath: String? = null
    private var selectedDate: Calendar = Calendar.getInstance()
    private var selectedCategoryId: Long = 0
    private var capturedBitmap: Bitmap? = null
    private var availableCategories: List<Category> = emptyList()

    private val textRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            openCamera()
        } else {
            Toast.makeText(this, "Camera permission is required", Toast.LENGTH_SHORT).show()
        }
    }

    private val takePictureLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        if (success) {
            currentPhotoPath?.let { path ->
                displayImage(path)
                binding.btnScanText.isEnabled = true
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAddPersonalExpenseBinding.inflate(layoutInflater)
        setContentView(binding.root)

        viewModel = ViewModelProvider(this)[AddExpenseViewModel::class.java]

        setupUI()
        observeData()
        setupBackPressedCallback()
    }

    private fun setupBackPressedCallback() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                finish()
            }
        })
    }

    private fun setupUI() {
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        updateDateDisplay()

        binding.btnCaptureReceipt.setOnClickListener {
            checkCameraPermission()
        }

        binding.btnScanText.setOnClickListener {
            scanTextFromImage()
        }

        binding.btnScanText.isEnabled = false

        binding.etDate.setOnClickListener {
            showDatePicker()
        }

        binding.btnSaveExpense.setOnClickListener {
            saveExpense()
        }

        binding.llCameraPrompt.setOnClickListener {
            checkCameraPermission()
        }
    }

    private fun observeData() {
        viewModel.categories.observe(this) { categories ->
            setupCategoryDropdown(categories)
        }
    }

    private fun setupCategoryDropdown(categories: List<Category>) {
        availableCategories = categories
        val categoryNames = categories.map { it.name }
        val adapter = ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, categoryNames)
        binding.actvCategory.setAdapter(adapter)

        binding.actvCategory.setOnItemClickListener { _, _, position, _ ->
            selectedCategoryId = categories[position].id
        }

        if (categories.isNotEmpty() && selectedCategoryId == 0L) {
            binding.actvCategory.setText(categories[0].name, false)
            selectedCategoryId = categories[0].id
        }
    }

    private fun checkCameraPermission() {
        when {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED -> {
                openCamera()
            }
            else -> {
                requestPermissionLauncher.launch(Manifest.permission.CAMERA)
            }
        }
    }

    private fun openCamera() {
        val photoFile = try {
            createImageFile()
        } catch (ex: IOException) {
            Toast.makeText(this, "Error creating image file", Toast.LENGTH_SHORT).show()
            null
        }

        photoFile?.also {
            val photoURI: Uri = FileProvider.getUriForFile(
                this,
                "com.billbuddy.app.fileprovider",
                it
            )
            takePictureLauncher.launch(photoURI)
        }
    }

    @Throws(IOException::class)
    private fun createImageFile(): File {
        val timeStamp: String = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val storageDir: File? = getExternalFilesDir(Environment.DIRECTORY_PICTURES)
        return File.createTempFile(
            "RECEIPT_${timeStamp}_",
            ".jpg",
            storageDir
        ).apply {
            currentPhotoPath = absolutePath
        }
    }

    private fun displayImage(imagePath: String) {
        try {
            val bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val source = ImageDecoder.createSource(contentResolver, Uri.fromFile(File(imagePath)))
                ImageDecoder.decodeBitmap(source)
            } else {
                @Suppress("DEPRECATION")
                MediaStore.Images.Media.getBitmap(contentResolver, Uri.fromFile(File(imagePath)))
            }

            capturedBitmap = bitmap
            binding.ivReceiptPreview.setImageBitmap(bitmap)
            binding.ivReceiptPreview.visibility = View.VISIBLE
            binding.llCameraPrompt.visibility = View.GONE
        } catch (e: IOException) {
            e.printStackTrace()
            Toast.makeText(this, "Error loading image", Toast.LENGTH_SHORT).show()
        }
    }

    private fun scanTextFromImage() {
        val image = try {
            currentPhotoPath?.let { path ->
                InputImage.fromFilePath(this, Uri.fromFile(File(path)))
            } ?: capturedBitmap?.let { InputImage.fromBitmap(it, 0) }
        } catch (e: IOException) {
            capturedBitmap?.let { InputImage.fromBitmap(it, 0) }
        }

        if (image == null) {
            Toast.makeText(this, "Please capture an image first", Toast.LENGTH_SHORT).show()
            return
        }

        textRecognizer.process(image)
            .addOnSuccessListener { visionText ->
                processExtractedVisionText(visionText)
            }
            .addOnFailureListener { e ->
                Toast.makeText(this, "Text recognition failed: ${e.message}", Toast.LENGTH_SHORT).show()
            }
    }

    private fun processExtractedVisionText(visionText: Text) {
        if (visionText.text.isBlank()) {
            Toast.makeText(this, "No text found in image", Toast.LENGTH_SHORT).show()
            return
        }

        val parsed = ReceiptParser.parse(visionText, availableCategories)
        binding.tvScannedText.text = parsed.reconstructedText

        val detectedItems = mutableListOf<String>()

        if (!parsed.title.isNullOrBlank() && binding.etExpenseTitle.text.isNullOrBlank()) {
            binding.etExpenseTitle.setText(parsed.title)
            detectedItems.add("Title: ${parsed.title}")
        }

        parsed.totalAmount?.let { amount ->
            binding.etAmount.setText(String.format(Locale.US, "%.2f", amount))
            detectedItems.add("Total: ₱${String.format(Locale.US, "%.2f", amount)}")
        }

        parsed.date?.let { receiptDate ->
            selectedDate.time = receiptDate
            updateDateDisplay()
            val dateStr = SimpleDateFormat("MMM dd, yyyy", Locale.US).format(receiptDate)
            detectedItems.add("Date: $dateStr")
        }

        parsed.suggestedCategory?.let { category ->
            binding.actvCategory.setText(category.name, false)
            selectedCategoryId = category.id
            detectedItems.add("Category: ${category.name}")
        }

        if (detectedItems.isNotEmpty()) {
            Toast.makeText(this, "Detected — ${detectedItems.joinToString(" | ")}", Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(this, "Could not auto-detect details. Please enter manually.", Toast.LENGTH_LONG).show()
        }
    }

    private fun showDatePicker() {
        DatePickerDialog(
            this,
            { _, year, month, dayOfMonth ->
                selectedDate.set(year, month, dayOfMonth)
                updateDateDisplay()
            },
            selectedDate.get(Calendar.YEAR),
            selectedDate.get(Calendar.MONTH),
            selectedDate.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    private fun updateDateDisplay() {
        val dateFormat = SimpleDateFormat("MMM dd, yyyy", Locale.US)
        binding.etDate.setText(dateFormat.format(selectedDate.time))
    }

    private fun saveExpense() {
        val title = binding.etExpenseTitle.text.toString().trim()
        val amountStr = binding.etAmount.text.toString().trim()
        val notes = binding.etNotes.text.toString().trim()

        if (title.isEmpty()) {
            binding.etExpenseTitle.error = "Title is required"
            return
        }

        if (amountStr.isEmpty()) {
            binding.etAmount.error = "Amount is required"
            return
        }

        val amount = amountStr.toDoubleOrNull()
        if (amount == null || amount <= 0) {
            binding.etAmount.error = "Please enter a valid amount"
            return
        }

        val expense = Expense(
            title = title,
            amount = amount,
            categoryId = selectedCategoryId,
            date = selectedDate.time,
            notes = notes.ifBlank { null },
            receiptImagePath = currentPhotoPath,
            isPersonal = true
        )

        viewModel.saveExpense(expense)

        Toast.makeText(this, "Expense saved successfully", Toast.LENGTH_SHORT).show()
        finish()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            android.R.id.home -> {
                finish()
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        textRecognizer.close()
    }
}